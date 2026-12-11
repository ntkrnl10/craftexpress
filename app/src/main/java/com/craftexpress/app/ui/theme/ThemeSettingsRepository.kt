package com.craftexpress.app.ui.theme

import androidx.compose.runtime.Immutable
import com.craftexpress.app.data.SimpleJson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

enum class AppThemeMode(val key: String) {
    DARKROOM("darkroom"),
    SYSTEM("system"),
    DARK("dark"),
    LIGHT("light"),
    ;

    companion object {
        fun fromKey(key: String?): AppThemeMode {
            val clean = key?.trim() ?: return DARKROOM
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: DARKROOM
        }
    }
}

@Immutable
data class ThemeSettings(
    val themeMode: AppThemeMode = AppThemeMode.DARKROOM,
    val useDynamicColor: Boolean = false,
    val hardwareAccelerationEnabled: Boolean = true,
    val newFloatingBarEnabled: Boolean = true,
    val autoSaveDraftsEnabled: Boolean = true,
)

interface ThemeSettingsRepository {
    val settings: StateFlow<ThemeSettings>
    suspend fun loadSettings() = Unit
    suspend fun setThemeMode(mode: AppThemeMode)
    suspend fun setUseDynamicColor(enabled: Boolean)
    suspend fun setHardwareAccelerationEnabled(enabled: Boolean)
    suspend fun setNewFloatingBarEnabled(enabled: Boolean)
    suspend fun setAutoSaveDraftsEnabled(enabled: Boolean)
}

class InMemoryThemeSettingsRepository(
    initial: ThemeSettings = ThemeSettings(),
) : ThemeSettingsRepository {
    private val _settings = MutableStateFlow(initial)
    override val settings: StateFlow<ThemeSettings> = _settings.asStateFlow()

    override suspend fun setThemeMode(mode: AppThemeMode) {
        _settings.value = _settings.value.copy(themeMode = mode)
    }

    override suspend fun setUseDynamicColor(enabled: Boolean) {
        _settings.value = _settings.value.copy(useDynamicColor = enabled)
    }

    override suspend fun setHardwareAccelerationEnabled(enabled: Boolean) {
        _settings.value = _settings.value.copy(hardwareAccelerationEnabled = enabled)
    }

    override suspend fun setNewFloatingBarEnabled(enabled: Boolean) {
        _settings.value = _settings.value.copy(newFloatingBarEnabled = enabled)
    }

    override suspend fun setAutoSaveDraftsEnabled(enabled: Boolean) {
        _settings.value = _settings.value.copy(autoSaveDraftsEnabled = enabled)
    }
}

/**
 * Local atomic-JSON repository for [ThemeSettings].
 * Supports deferred asynchronous preload (`preloadSync = false`) so launch avoids blocking frame 1 on eMMC I/O.
 */
class LocalThemeSettingsRepository(
    private val storageFile: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    preloadSync: Boolean = true,
) : ThemeSettingsRepository {

    private val mutex = Mutex()
    @Volatile
    private var loadedFromDisk = preloadSync
    private val _settings = MutableStateFlow(
        if (preloadSync) runCatching { readFromDisk() }.getOrDefault(ThemeSettings()) else ThemeSettings(),
    )
    override val settings: StateFlow<ThemeSettings> = _settings.asStateFlow()

    override suspend fun loadSettings() {
        if (loadedFromDisk) return
        withContext(ioDispatcher) {
            mutex.withLock {
                if (!loadedFromDisk) {
                    _settings.value = runCatching { readFromDisk() }.getOrDefault(ThemeSettings())
                    loadedFromDisk = true
                }
            }
        }
    }

    override suspend fun setThemeMode(mode: AppThemeMode) {
        updateSettings { it.copy(themeMode = mode) }
    }

    override suspend fun setUseDynamicColor(enabled: Boolean) {
        updateSettings { it.copy(useDynamicColor = enabled) }
    }

    override suspend fun setHardwareAccelerationEnabled(enabled: Boolean) {
        updateSettings { it.copy(hardwareAccelerationEnabled = enabled) }
    }

    override suspend fun setNewFloatingBarEnabled(enabled: Boolean) {
        updateSettings { it.copy(newFloatingBarEnabled = enabled) }
    }

    override suspend fun setAutoSaveDraftsEnabled(enabled: Boolean) {
        updateSettings { it.copy(autoSaveDraftsEnabled = enabled) }
    }

    private suspend fun updateSettings(transform: (ThemeSettings) -> ThemeSettings) {
        withContext(ioDispatcher) {
            mutex.withLock {
                val base = if (loadedFromDisk) {
                    _settings.value
                } else {
                    loadedFromDisk = true
                    runCatching { readFromDisk() }.getOrDefault(_settings.value)
                }
                val updated = transform(base)
                if (updated == _settings.value && loadedFromDisk) return@withLock
                _settings.value = updated
                runCatching { writeAtomically(updated) }
            }
        }
    }

    private fun readFromDisk(): ThemeSettings {
        if (!storageFile.exists()) return ThemeSettings()
        val raw = storageFile.readText(Charsets.UTF_8)
        if (raw.isBlank()) return ThemeSettings()
        val root = SimpleJson.parseObject(raw)
        return ThemeSettings(
            themeMode = AppThemeMode.fromKey(root[KEY_THEME_MODE] as? String),
            useDynamicColor = (root[KEY_USE_DYNAMIC_COLOR] as? Boolean) ?: false,
            hardwareAccelerationEnabled = (root[KEY_HARDWARE_ACCELERATION] as? Boolean) ?: true,
            newFloatingBarEnabled = (root[KEY_NEW_FLOATING_BAR] as? Boolean) ?: true,
            autoSaveDraftsEnabled = (root[KEY_AUTO_SAVE_DRAFTS] as? Boolean) ?: true,
        )
    }

    private fun writeAtomically(value: ThemeSettings) {
        val payload = buildString {
            append('{')
            append('"').append(KEY_VERSION).append("\":").append(SCHEMA_VERSION).append(',')
            append('"').append(KEY_THEME_MODE).append("\":\"").append(SimpleJson.escape(value.themeMode.key)).append("\",")
            append('"').append(KEY_USE_DYNAMIC_COLOR).append("\":").append(value.useDynamicColor).append(',')
            append('"').append(KEY_HARDWARE_ACCELERATION).append("\":").append(value.hardwareAccelerationEnabled).append(',')
            append('"').append(KEY_NEW_FLOATING_BAR).append("\":").append(value.newFloatingBarEnabled).append(',')
            append('"').append(KEY_AUTO_SAVE_DRAFTS).append("\":").append(value.autoSaveDraftsEnabled)
            append('}')
        }
        SimpleJson.writeTextAtomically(storageFile, payload)
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val KEY_VERSION = "version"
        const val KEY_THEME_MODE = "themeMode"
        const val KEY_USE_DYNAMIC_COLOR = "useDynamicColor"
        const val KEY_HARDWARE_ACCELERATION = "hardwareAccelerationEnabled"
        const val KEY_NEW_FLOATING_BAR = "newFloatingBarEnabled"
        const val KEY_AUTO_SAVE_DRAFTS = "autoSaveDraftsEnabled"
    }
}
