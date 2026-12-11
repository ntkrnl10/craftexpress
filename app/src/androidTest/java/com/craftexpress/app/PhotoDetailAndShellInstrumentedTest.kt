package com.craftexpress.app

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import com.craftexpress.app.data.PhotoAlbum
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.ui.detail.PhotoDetailContent
import com.craftexpress.app.ui.detail.PhotoDetailUiState
import com.craftexpress.app.ui.library.GridDensity
import com.craftexpress.app.ui.library.LibraryScreenContent
import com.craftexpress.app.ui.library.LibraryScreenState
import com.craftexpress.app.ui.library.LibraryTab
import com.craftexpress.app.ui.settings.AboutScreen
import com.craftexpress.app.ui.settings.SettingsScreenContent
import com.craftexpress.app.ui.theme.AppThemeMode
import com.craftexpress.app.ui.theme.CraftExpressDarkColorScheme
import com.craftexpress.app.ui.theme.CraftExpressTheme
import com.craftexpress.app.ui.theme.DarkBackground
import com.craftexpress.app.ui.theme.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoDetailAndShellInstrumentedTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun bottomNavigationSwitchesBetweenPhotosAlbumsAndExportedTabs() {
        val sample = LibraryPhoto(
            id = "p-1",
            uri = "content://media/1",
            displayName = "IMG_001.jpg",
            mimeType = "image/jpeg",
            width = 1200,
            height = 900,
            sizeBytes = 100_000L,
            dateTakenEpochMs = 1_700_000_000_000L,
            dateAddedEpochMs = 1_700_000_000_000L,
            bucketId = "camera",
            bucketDisplayName = "Camera",
        )
        val album = PhotoAlbum(
            id = "camera",
            name = "Camera",
            coverPhoto = sample,
            photoCount = 1,
            photos = listOf(sample),
        )

        composeTestRule.setContent {
            var currentTab by remember { mutableStateOf(LibraryTab.PHOTOS) }
            CraftExpressTheme {
                LibraryScreenContent(
                    uiState = LibraryScreenState.Content(
                        photos = listOf(sample),
                        gridDensity = GridDensity.Comfortable,
                        isImporting = false,
                        selectedTab = currentTab,
                        albums = listOf(album),
                        exportedPhotos = emptyList(),
                    ),
                    snackbarHostState = SnackbarHostState(),
                    onImportClick = {},
                    onRetryClick = {},
                    onToggleGridDensity = {},
                    onPhotoClick = {},
                    selectedTab = currentTab,
                    onSelectTab = { currentTab = it },
                )
            }
        }

        composeTestRule.onNodeWithTag("library_bottom_nav").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_tab_photos").assertIsSelected()
        composeTestRule.onNodeWithTag("filter_chip_all").assertIsDisplayed()
        composeTestRule.onNodeWithTag("filter_chip_edited").assertIsDisplayed()
        composeTestRule.onNodeWithTag("filter_chip_favorites").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_tab_albums").performClick()
        composeTestRule.onNodeWithTag("nav_tab_albums").assertIsSelected()
        composeTestRule.onNodeWithTag("albums_grid").assertIsDisplayed()
        composeTestRule.onNodeWithText("Camera").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_tab_exported").performClick()
        composeTestRule.onNodeWithTag("nav_tab_exported").assertIsSelected()
        composeTestRule.onNodeWithTag("exported_empty_state").assertIsDisplayed()
    }

    @Test
    fun settingsScreenDropdownTogglesThemeModeAndDynamicColorWithoutOverlap() {
        var aboutClicked = false
        var latestSettings = ThemeSettings(AppThemeMode.DARKROOM, false)
        composeTestRule.setContent {
            var settings by remember { mutableStateOf(ThemeSettings(AppThemeMode.DARKROOM, false)) }
            CraftExpressTheme(
                themeMode = settings.themeMode,
                useDynamicColor = settings.useDynamicColor,
            ) {
                SettingsScreenContent(
                    settings = settings,
                    isDynamicColorSupported = true,
                    versionLabel = "0.1.0 (1)",
                    onNavigateBack = {},
                    onSelectThemeMode = { mode ->
                        settings = settings.copy(themeMode = mode)
                        latestSettings = settings
                    },
                    onToggleDynamicColor = { enabled ->
                        settings = settings.copy(useDynamicColor = enabled)
                        latestSettings = settings
                    },
                    onOpenAbout = { aboutClicked = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Settings").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_appearance_dropdown").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("settings_theme_darkroom").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_theme_system").assertIsDisplayed().performClick()
        assertEquals(AppThemeMode.SYSTEM, latestSettings.themeMode)

        composeTestRule.onNodeWithTag("settings_appearance_dropdown").performClick()
        composeTestRule.onNodeWithTag("settings_theme_light").assertIsDisplayed().performClick()
        assertEquals(AppThemeMode.LIGHT, latestSettings.themeMode)

        composeTestRule.onNodeWithTag("settings_dynamic_color_switch").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_dynamic_color_title", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_dynamic_editor_note").assertIsDisplayed()

        val titleBounds = composeTestRule.onNodeWithTag("settings_dynamic_color_title", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val noteBounds = composeTestRule.onNodeWithTag("settings_dynamic_editor_note").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected editor neutral note ($noteBounds) cleanly below dynamic color title ($titleBounds)",
            titleBounds.bottom <= noteBounds.top,
        )

        composeTestRule.onNodeWithTag("settings_about_row").assertIsDisplayed().performClick()
        assertTrue(aboutClicked)
    }

    @Test
    fun photoDetailRendersActionsTogglesFavoriteAndSupportsHorizontalSwipe() {
        val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file1 = File(cacheDir, "detail_test_1.png")
        val file2 = File(cacheDir, "detail_test_2.png")
        listOf(file1, file2).forEachIndexed { idx, file ->
            val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(if (idx == 0) 0xFF335577.toInt() else 0xFF775533.toInt())
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()
        }
        val p1 = LibraryPhoto(
            id = "p-1",
            uri = Uri.fromFile(file1).toString(),
            displayName = "First.jpg",
            mimeType = "image/jpeg",
            width = 1600,
            height = 1200,
            sizeBytes = 250_000L,
            dateTakenEpochMs = 1_700_000_000_000L,
            dateAddedEpochMs = 1_700_000_000_000L,
        )
        val p2 = LibraryPhoto(
            id = "p-2",
            uri = Uri.fromFile(file2).toString(),
            displayName = "Second.jpg",
            mimeType = "image/jpeg",
            width = 1600,
            height = 1200,
            sizeBytes = 350_000L,
            dateTakenEpochMs = 1_700_000_001_000L,
            dateAddedEpochMs = 1_700_000_001_000L,
        )
        var editClickedId: String? = null
        var favoriteState = false

        composeTestRule.setContent {
            var currentIndex by remember { mutableIntStateOf(0) }
            var isFav by remember { mutableStateOf(false) }
            val collection = listOf(p1, p2)

            CraftExpressTheme {
                PhotoDetailContent(
                    uiState = PhotoDetailUiState.Ready(
                        photo = collection[currentIndex],
                        details = null,
                        isReadable = true,
                        collection = collection,
                        currentIndex = currentIndex,
                        isFavorite = isFav,
                    ),
                    createGpuPreviewEffect = { _, _, _ -> null },
                    onNavigateBack = {},
                    onPageSettled = { idx ->
                        if (idx in collection.indices) currentIndex = idx
                    },
                    onToggleFavorite = {
                        isFav = !isFav
                        favoriteState = isFav
                    },
                    onEditClick = { id -> editClickedId = id },
                    onConfirmRemove = {},
                )
            }
        }

        composeTestRule.onNodeWithText("First.jpg").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_favorite_button").assertIsDisplayed().performClick()
        assertTrue(favoriteState)

        composeTestRule.onNodeWithTag("detail_share_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_edit_button").assertIsDisplayed()

        // Swipe horizontally to second photo
        composeTestRule.onNodeWithTag("detail_horizontal_pager").performTouchInput { swipeLeft() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Second.jpg").assertIsDisplayed()

        composeTestRule.onNodeWithTag("detail_edit_button").performClick()
        assertEquals("p-2", editClickedId)
    }

    @Test
    fun photoDetailMissingOrCheckingPhotoNeverExposesBottomActionButtons() {
        val missing = LibraryPhoto(
            id = "missing-1",
            uri = "content://media/missing",
            displayName = "Missing.jpg",
            mimeType = "image/jpeg",
            width = 800,
            height = 600,
            sizeBytes = 10_000L,
            dateTakenEpochMs = 1_700_000_000_000L,
            dateAddedEpochMs = 1_700_000_000_000L,
        )

        composeTestRule.setContent {
            CraftExpressTheme {
                PhotoDetailContent(
                    uiState = PhotoDetailUiState.Ready(
                        photo = missing,
                        details = null,
                        isReadable = false,
                        isCheckingAvailability = false,
                    ),
                    createGpuPreviewEffect = { _, _, _ -> null },
                    onNavigateBack = {},
                    onEditClick = {},
                    onConfirmRemove = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Original file unavailable").assertIsDisplayed()
        composeTestRule.onNodeWithText("Remove from library").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_favorite_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("detail_share_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("detail_edit_button").assertDoesNotExist()
    }

    @Test
    fun photoDetailCheckingAvailabilityHidesBottomActionButtons() {
        val checking = LibraryPhoto(
            id = "checking-1",
            uri = "content://media/checking",
            displayName = "Checking.jpg",
            mimeType = "image/jpeg",
            width = 800,
            height = 600,
            sizeBytes = 10_000L,
            dateTakenEpochMs = 1_700_000_000_000L,
            dateAddedEpochMs = 1_700_000_000_000L,
        )

        composeTestRule.setContent {
            CraftExpressTheme {
                PhotoDetailContent(
                    uiState = PhotoDetailUiState.Ready(
                        photo = checking,
                        details = null,
                        isReadable = false,
                        isCheckingAvailability = true,
                    ),
                    createGpuPreviewEffect = { _, _, _ -> null },
                    onNavigateBack = {},
                    onEditClick = {},
                    onConfirmRemove = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("detail_favorite_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("detail_share_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("detail_edit_button").assertDoesNotExist()
    }

    @Test
    fun darkroomDynamicColorAppliesWallpaperAccentWhileKeepingEditorNeutral() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return

        var expectedDynamicPrimary = Color.Unspecified
        var darkroomDynamicPrimary = Color.Unspecified
        var darkroomDynamicBackground = Color.Unspecified
        var editorNeutralPrimary = Color.Unspecified

        composeTestRule.setContent {
            val context = LocalContext.current
            expectedDynamicPrimary = dynamicDarkColorScheme(context).primary

            CraftExpressTheme(
                themeMode = AppThemeMode.DARKROOM,
                useDynamicColor = true,
            ) {
                darkroomDynamicPrimary = MaterialTheme.colorScheme.primary
                darkroomDynamicBackground = MaterialTheme.colorScheme.background
            }
            CraftExpressTheme(
                themeMode = AppThemeMode.DARKROOM,
                useDynamicColor = true,
                forceDarkroomNeutral = true,
            ) {
                editorNeutralPrimary = MaterialTheme.colorScheme.primary
            }
        }

        assertEquals(expectedDynamicPrimary, darkroomDynamicPrimary)
        assertEquals(DarkBackground, darkroomDynamicBackground)
        assertEquals(CraftExpressDarkColorScheme.primary, editorNeutralPrimary)
    }

    @Test
    fun aboutScreenDisplaysUpdatedRowsAndOpensOpenSourceLicensesDialog() {
        composeTestRule.setContent {
            CraftExpressTheme {
                AboutScreen(onNavigateBack = {})
            }
        }

        composeTestRule.onNodeWithText("Capabilities & Formats").assertDoesNotExist()
        composeTestRule.onNodeWithText("Privacy & Offline").assertDoesNotExist()

        composeTestRule.onNodeWithTag("about_logo").assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_app_name").assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_description").assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_version").assertIsDisplayed()
        composeTestRule.onNodeWithText("arm64").assertIsDisplayed()
        composeTestRule.onNodeWithText("Developer: 1clangg").assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_copy_build_info").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_updates_row").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_discord_row").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("discord.gg/ahzZMZ5BHk").assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_licenses_row").performScrollTo().assertIsDisplayed().performClick()

        composeTestRule.onNodeWithTag("about_licenses_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Jetpack Compose & Material 3").assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_licenses_close").performClick()
        composeTestRule.onNodeWithTag("about_licenses_dialog").assertDoesNotExist()
    }
}
