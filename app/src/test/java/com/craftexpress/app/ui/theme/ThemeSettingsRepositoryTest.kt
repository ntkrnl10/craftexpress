package com.craftexpress.app.ui.theme

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ThemeSettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun persistsAndRestoresAllThemeModesAndDynamicColor() = runTest {
        val file = File(tempFolder.root, "theme_settings.json")
        val repo = LocalThemeSettingsRepository(file, Dispatchers.Unconfined)
        assertEquals(ThemeSettings(AppThemeMode.DARKROOM, useDynamicColor = false), repo.settings.value)

        for (mode in AppThemeMode.entries) {
            repo.setThemeMode(mode)
            repo.setUseDynamicColor(mode != AppThemeMode.DARKROOM)

            val reloaded = LocalThemeSettingsRepository(file, Dispatchers.Unconfined)
            assertEquals(mode, reloaded.settings.value.themeMode)
            assertEquals(mode != AppThemeMode.DARKROOM, reloaded.settings.value.useDynamicColor)
        }
    }

    @Test
    fun recoversGracefullyFromCorruptFileAndResolvesDarkThemeCorrectly() {
        val file = File(tempFolder.root, "corrupt_theme.json").apply {
            writeText("{{corrupt")
        }
        val repo = LocalThemeSettingsRepository(file, Dispatchers.Unconfined)
        assertEquals(ThemeSettings(AppThemeMode.DARKROOM, useDynamicColor = false), repo.settings.value)

        assertTrue(isDarkThemeFor(AppThemeMode.DARKROOM, systemInDarkTheme = false))
        assertTrue(isDarkThemeFor(AppThemeMode.DARK, systemInDarkTheme = false))
        assertFalse(isDarkThemeFor(AppThemeMode.LIGHT, systemInDarkTheme = true))
        assertTrue(isDarkThemeFor(AppThemeMode.SYSTEM, systemInDarkTheme = true))
        assertFalse(isDarkThemeFor(AppThemeMode.SYSTEM, systemInDarkTheme = false))
    }

    @Test
    fun resolvesDynamicColorEligibilityAcrossApiLevelsAndDarkroomNeutral() {
        assertTrue(
            shouldUseDynamicColor(
                useDynamicColor = true,
                forceDarkroomNeutral = false,
                sdkInt = Build.VERSION_CODES.S,
            ),
        )
        assertFalse(
            shouldUseDynamicColor(
                useDynamicColor = true,
                forceDarkroomNeutral = false,
                sdkInt = Build.VERSION_CODES.R,
            ),
        )
        assertFalse(
            shouldUseDynamicColor(
                useDynamicColor = true,
                forceDarkroomNeutral = true,
                sdkInt = Build.VERSION_CODES.S,
            ),
        )
        assertFalse(
            shouldUseDynamicColor(
                useDynamicColor = false,
                forceDarkroomNeutral = false,
                sdkInt = Build.VERSION_CODES.S,
            ),
        )
    }

    @Test
    fun persistsHardwareAccelerationNewBarAndAutoSaveDraftsAndMigratesLegacyJson() = runTest {
        val file = File(tempFolder.root, "theme_ms11f.json")
        file.writeText("""{"version":1,"themeMode":"dark","useDynamicColor":true}""")

        val legacyLoaded = LocalThemeSettingsRepository(file, Dispatchers.Unconfined)
        assertEquals(AppThemeMode.DARK, legacyLoaded.settings.value.themeMode)
        assertTrue(legacyLoaded.settings.value.useDynamicColor)
        assertTrue(legacyLoaded.settings.value.hardwareAccelerationEnabled)
        assertTrue(legacyLoaded.settings.value.newFloatingBarEnabled)
        assertTrue(legacyLoaded.settings.value.autoSaveDraftsEnabled)

        legacyLoaded.setHardwareAccelerationEnabled(false)
        legacyLoaded.setNewFloatingBarEnabled(false)
        legacyLoaded.setAutoSaveDraftsEnabled(false)

        val reloaded = LocalThemeSettingsRepository(file, Dispatchers.Unconfined)
        assertFalse(reloaded.settings.value.hardwareAccelerationEnabled)
        assertFalse(reloaded.settings.value.newFloatingBarEnabled)
        assertFalse(reloaded.settings.value.autoSaveDraftsEnabled)
    }

    @Test
    fun deferredPreloadStartsWithDefaultsAndHydratesAsyncWithoutClobbering() = runTest {
        val file = File(tempFolder.root, "theme_deferred.json")
        val initialWriter = LocalThemeSettingsRepository(file, Dispatchers.Unconfined)
        initialWriter.setThemeMode(AppThemeMode.LIGHT)
        initialWriter.setUseDynamicColor(true)

        val deferred = LocalThemeSettingsRepository(
            storageFile = file,
            ioDispatcher = Dispatchers.Unconfined,
            preloadSync = false,
        )
        // Must start cleanly with defaults before loadSettings() runs.
        assertEquals(ThemeSettings(), deferred.settings.value)

        deferred.loadSettings()
        assertEquals(AppThemeMode.LIGHT, deferred.settings.value.themeMode)
        assertTrue(deferred.settings.value.useDynamicColor)

        // Updating before explicit loadSettings() must also hydrate disk state first.
        val deferredUpdate = LocalThemeSettingsRepository(
            storageFile = file,
            ioDispatcher = Dispatchers.Unconfined,
            preloadSync = false,
        )
        deferredUpdate.setThemeMode(AppThemeMode.SYSTEM)
        assertEquals(AppThemeMode.SYSTEM, deferredUpdate.settings.value.themeMode)
        assertTrue(deferredUpdate.settings.value.useDynamicColor)
    }
}
