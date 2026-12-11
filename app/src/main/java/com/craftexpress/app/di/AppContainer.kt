package com.craftexpress.app.di

import android.content.ComponentCallbacks2
import android.content.Context
import com.craftexpress.app.data.AndroidPhotoMetadataReader
import com.craftexpress.app.data.FavoritesRepository
import com.craftexpress.app.data.LibraryPreferencesRepository
import com.craftexpress.app.data.LocalFavoritesRepository
import com.craftexpress.app.data.LocalLibraryPreferencesRepository
import com.craftexpress.app.data.LocalPhotoLibraryRepository
import com.craftexpress.app.data.PhotoLibraryRepository
import com.craftexpress.app.data.PhotoMetadataReader
import com.craftexpress.app.editing.ai.InteractiveObjectMaskEngine
import com.craftexpress.app.editing.ai.LiteRtSubjectMaskEngine
import com.craftexpress.app.editing.ai.MediaPipeInteractiveObjectMaskEngine
import com.craftexpress.app.editing.ai.SubjectMaskEngine
import com.craftexpress.app.editing.depth.DepthEstimationEngine
import com.craftexpress.app.editing.depth.LiteRtDepthEstimationEngine
import com.craftexpress.app.editing.export.LinearDngWriter
import com.craftexpress.app.editing.export.PhotoExportEngine
import com.craftexpress.app.editing.face.FaceLandmarkEngine
import com.craftexpress.app.editing.face.MediaPipeFaceLandmarkEngine
import com.craftexpress.app.editing.persistence.DraftThumbnailStore
import com.craftexpress.app.editing.persistence.EditSessionRepository
import com.craftexpress.app.editing.persistence.LocalDraftThumbnailStore
import com.craftexpress.app.editing.persistence.LocalEditSessionRepository
import com.craftexpress.app.editing.pipeline.AdaptiveDeviceProfile
import com.craftexpress.app.editing.pipeline.DeviceMemoryTier
import com.craftexpress.app.editing.pipeline.PhotoEditingEngine
import com.craftexpress.app.editing.pipeline.SourceImageDecoder
import com.craftexpress.app.editing.presets.LocalPresetRepository
import com.craftexpress.app.editing.presets.PresetRepository
import com.craftexpress.app.editing.vision.CubeLutRegistry
import com.craftexpress.app.editing.vision.ReferenceColorMatchAnalyzer
import com.craftexpress.app.editing.vision.ReferenceColorStats
import com.craftexpress.app.editing.watermark.WatermarkLogoCache
import com.craftexpress.app.ui.theme.LocalThemeSettingsRepository
import com.craftexpress.app.ui.theme.ThemeSettingsRepository
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    val backgroundWorkScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val deviceProfile: AdaptiveDeviceProfile by lazy {
        DeviceMemoryTier.detect(appContext)
    }

    init {
        backgroundWorkScope.launch(Dispatchers.IO) {
            CubeLutRegistry.configureStorageDir(File(appContext.filesDir, LUTS_DIR))
        }
    }

    val watermarkLogoStorageDir: File
        get() = File(appContext.filesDir, WATERMARKS_DIR)

    val draftThumbnailStore: DraftThumbnailStore by lazy {
        LocalDraftThumbnailStore(
            storageDir = File(appContext.filesDir, DRAFT_THUMBS_DIR),
        )
    }

    private val photoMetadataReader: PhotoMetadataReader by lazy {
        AndroidPhotoMetadataReader(appContext)
    }

    val photoLibraryRepository: PhotoLibraryRepository by lazy {
        LocalPhotoLibraryRepository(
            context = appContext,
            metadataReader = photoMetadataReader,
        )
    }

    val editSessionRepository: EditSessionRepository by lazy {
        LocalEditSessionRepository(
            storageDir = File(appContext.filesDir, EDIT_SESSIONS_DIR),
        )
    }

    val favoritesRepository: FavoritesRepository by lazy {
        LocalFavoritesRepository(
            storageFile = File(appContext.filesDir, FAVORITES_FILE),
            preloadSync = false,
        )
    }

    val libraryPreferencesRepository: LibraryPreferencesRepository by lazy {
        LocalLibraryPreferencesRepository(
            storageFile = File(appContext.filesDir, LIBRARY_PREFS_FILE),
            preloadSync = false,
        )
    }

    val themeSettingsRepository: ThemeSettingsRepository by lazy {
        LocalThemeSettingsRepository(
            storageFile = File(appContext.filesDir, THEME_SETTINGS_FILE),
            preloadSync = false,
        )
    }

    val presetRepository: PresetRepository by lazy {
        LocalPresetRepository(
            storageDir = File(appContext.filesDir, PRESETS_DIR),
        )
    }

    private val photoEditingEngineLazy = lazy {
        CubeLutRegistry.configureStorageDir(File(appContext.filesDir, LUTS_DIR))
        PhotoEditingEngine(
            sourceDecoder = SourceImageDecoder(appContext),
            interactiveDraftMaxEdgePx = deviceProfile.interactiveDraftMaxEdgePx,
            hardwareAccelerationEnabledProvider = {
                themeSettingsRepository.settings.value.hardwareAccelerationEnabled
            },
        )
    }
    val photoEditingEngine: PhotoEditingEngine by photoEditingEngineLazy

    private val subjectMaskEngineLazy = lazy {
        LiteRtSubjectMaskEngine(context = appContext)
    }
    val subjectMaskEngine: SubjectMaskEngine by subjectMaskEngineLazy

    private val interactiveObjectMaskEngineLazy = lazy {
        MediaPipeInteractiveObjectMaskEngine(context = appContext)
    }
    val interactiveObjectMaskEngine: InteractiveObjectMaskEngine by interactiveObjectMaskEngineLazy

    private val faceLandmarkEngineLazy = lazy {
        MediaPipeFaceLandmarkEngine(context = appContext)
    }
    val faceLandmarkEngine: FaceLandmarkEngine by faceLandmarkEngineLazy

    private val depthEstimationEngineLazy = lazy {
        LiteRtDepthEstimationEngine(
            context = appContext,
            subjectMaskEngine = subjectMaskEngine,
        )
    }
    val depthEstimationEngine: DepthEstimationEngine by depthEstimationEngineLazy

    fun isAnyMlEngineInitialized(): Boolean =
        (subjectMaskEngineLazy.isInitialized() && subjectMaskEngineLazy.value.isInitialized) ||
            (interactiveObjectMaskEngineLazy.isInitialized() && interactiveObjectMaskEngineLazy.value.isInitialized) ||
            (faceLandmarkEngineLazy.isInitialized() && faceLandmarkEngineLazy.value.isInitialized) ||
            (depthEstimationEngineLazy.isInitialized() && depthEstimationEngineLazy.value.isInitialized)

    fun releaseInitializedMlEngines() {
        if (subjectMaskEngineLazy.isInitialized()) {
            subjectMaskEngineLazy.value.release()
        }
        if (interactiveObjectMaskEngineLazy.isInitialized()) {
            interactiveObjectMaskEngineLazy.value.releaseResources()
        }
        if (faceLandmarkEngineLazy.isInitialized()) {
            faceLandmarkEngineLazy.value.releaseResources()
        }
        if (depthEstimationEngineLazy.isInitialized()) {
            depthEstimationEngineLazy.value.release()
        }
    }

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        val shouldTrim = level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        if (shouldTrim) {
            if (photoEditingEngineLazy.isInitialized()) {
                photoEditingEngineLazy.value.trimIntermediateCaches()
            }
            CubeLutRegistry.trim()
            WatermarkLogoCache.trim()
            LinearDngWriter.trimScratchPool()
            releaseInitializedMlEngines()
        }
    }

    val photoExportEngine: PhotoExportEngine by lazy {
        CubeLutRegistry.configureStorageDir(File(appContext.filesDir, LUTS_DIR))
        PhotoExportEngine(
            context = appContext,
            subjectMaskEngine = subjectMaskEngine,
            interactiveObjectMaskEngine = interactiveObjectMaskEngine,
            faceLandmarkEngine = faceLandmarkEngine,
            depthEstimationEngine = depthEstimationEngine,
        )
    }

    suspend fun extractReferenceColorStats(uriString: String): ReferenceColorStats? =
        ReferenceColorMatchAnalyzer.extractStatsFromUri(
            context = appContext,
            uri = uriString.toUri(),
        )

    private companion object {
        const val EDIT_SESSIONS_DIR = "edit_sessions"
        const val DRAFT_THUMBS_DIR = "draft_thumbs"
        const val LUTS_DIR = "luts"
        const val WATERMARKS_DIR = "watermarks"
        const val PRESETS_DIR = "presets"
        const val FAVORITES_FILE = "craftexpress_favorites.json"
        const val LIBRARY_PREFS_FILE = "craftexpress_library_prefs.json"
        const val THEME_SETTINGS_FILE = "craftexpress_theme_settings.json"
    }
}
