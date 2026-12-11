package com.craftexpress.app

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.craftexpress.app.ui.library.LibraryScreenContent
import com.craftexpress.app.ui.library.LibraryScreenState
import com.craftexpress.app.ui.theme.CraftExpressTheme
import org.junit.Rule
import org.junit.Test

class CraftExpressAppTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun emptyLibraryStateDisplaysImportCallToAction() {
        composeTestRule.setContent {
            CraftExpressTheme {
                LibraryScreenContent(
                    uiState = LibraryScreenState.Empty,
                    snackbarHostState = SnackbarHostState(),
                    onImportClick = {},
                    onRetryClick = {},
                    onToggleGridDensity = {},
                    onPhotoClick = {},
                )
            }
        }

        composeTestRule.onNodeWithText("CraftExpress").assertIsDisplayed()
        composeTestRule.onNodeWithText("Your library is empty").assertIsDisplayed()
        composeTestRule.onNodeWithText("Import photos").assertIsDisplayed()
    }
}
