package com.craftexpress.app.ui.navigation

import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.craftexpress.app.R
import com.craftexpress.app.data.ExternalImageRequest
import com.craftexpress.app.data.ExternalIntentImporter
import com.craftexpress.app.data.ExternalLaunchMode
import com.craftexpress.app.di.AppContainer
import com.craftexpress.app.ui.detail.PhotoDetailScreen
import com.craftexpress.app.ui.detail.PhotoDetailViewModel
import com.craftexpress.app.ui.editor.PhotoEditorScreen
import com.craftexpress.app.ui.editor.PhotoEditorViewModel
import com.craftexpress.app.ui.library.LibraryScreen
import com.craftexpress.app.ui.library.LibraryViewModel
import com.craftexpress.app.ui.settings.AboutScreen
import com.craftexpress.app.ui.settings.SettingsScreen
import com.craftexpress.app.ui.theme.CraftExpressTheme
import kotlinx.coroutines.launch

sealed class CraftExpressDestination(val route: String) {
    data object Library : CraftExpressDestination("library")

    data object Settings : CraftExpressDestination("settings")

    data object About : CraftExpressDestination("about")

    data object PhotoDetail : CraftExpressDestination("photo/{$ARG_PHOTO_ID}") {
        fun createRoute(photoId: String): String = "photo/${Uri.encode(photoId)}"
    }

    data object PhotoEditor : CraftExpressDestination(
        "editor/{$ARG_PHOTO_ID}?$ARG_EXTERNAL_EDIT={$ARG_EXTERNAL_EDIT}",
    ) {
        fun createRoute(photoId: String, isExternalEdit: Boolean = false): String =
            "editor/${Uri.encode(photoId)}?$ARG_EXTERNAL_EDIT=$isExternalEdit"
    }

    companion object {
        const val ARG_PHOTO_ID = "photoId"
        const val ARG_EXTERNAL_EDIT = "externalEdit"
    }
}

private val NavStandardEasing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)

@Composable
fun CraftExpressNavHost(
    appContainer: AppContainer,
    modifier: Modifier = Modifier,
    pendingExternalRequest: ExternalImageRequest? = null,
    onConsumeExternalRequest: (Long) -> Unit = {},
    onCompleteExternalEdit: (String, String) -> Unit = { _, _ -> },
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val themeSettings by appContainer.themeSettingsRepository.settings.collectAsStateWithLifecycle()
    val libraryViewModel: LibraryViewModel = viewModel(
        factory = LibraryViewModel.Factory(
            repository = appContainer.photoLibraryRepository,
            editSessionRepository = appContainer.editSessionRepository,
            favoritesRepository = appContainer.favoritesRepository,
            preferencesRepository = appContainer.libraryPreferencesRepository,
            draftThumbnailStore = appContainer.draftThumbnailStore,
        ),
    )

    val onNavigateBack = remember(navController) { { navController.popBackStack(); Unit } }
    val onOpenSettings = remember(navController) {
        {
            navController.navigate(CraftExpressDestination.Settings.route) {
                launchSingleTop = true
            }
        }
    }
    val onOpenAbout = remember(navController) {
        {
            navController.navigate(CraftExpressDestination.About.route) {
                launchSingleTop = true
            }
        }
    }
    val onOpenPhotoFromLibrary = remember(navController, libraryViewModel) {
        { photoId: String, collectionIds: List<String> ->
            libraryViewModel.setActiveViewerPhotoIds(collectionIds)
            navController.navigate(CraftExpressDestination.PhotoDetail.createRoute(photoId)) {
                launchSingleTop = true
            }
        }
    }
    val onOpenEditorFromDetail = remember(navController) {
        { activePhotoId: String ->
            navController.navigate(CraftExpressDestination.PhotoEditor.createRoute(activePhotoId)) {
                launchSingleTop = true
            }
        }
    }
    val onPhotoRemovedFromDetail = remember(navController, libraryViewModel) {
        { removedPhoto: com.craftexpress.app.data.model.LibraryPhoto ->
            libraryViewModel.onPhotoRemoved(removedPhoto)
            navController.popBackStack()
            Unit
        }
    }

    val externalImportScope = rememberCoroutineScope()
    var isImportingExternal by remember { mutableStateOf(false) }
    var activeExternalRequestId by rememberSaveable { mutableLongStateOf(-1L) }

    LaunchedEffect(pendingExternalRequest?.requestId) {
        val request = pendingExternalRequest ?: return@LaunchedEffect
        if (request.requestId == activeExternalRequestId) return@LaunchedEffect
        activeExternalRequestId = request.requestId
        externalImportScope.launch {
            isImportingExternal = true
            try {
                val preparedUri = ExternalIntentImporter.prepareImportableUri(
                    context = context,
                    request = request,
                )
                val importedPhoto = if (preparedUri != null) {
                    appContainer.photoLibraryRepository.importExternalPhoto(preparedUri)
                } else {
                    null
                }
                if (importedPhoto != null) {
                    navController.navigate(
                        CraftExpressDestination.PhotoEditor.createRoute(
                            photoId = importedPhoto.id,
                            isExternalEdit = request.mode == ExternalLaunchMode.EDIT,
                        ),
                    ) {
                        launchSingleTop = true
                    }
                } else {
                    Toast.makeText(
                        context,
                        context.getString(R.string.external_intent_import_failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            } finally {
                isImportingExternal = false
                onConsumeExternalRequest(request.requestId)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        NavHost(
        navController = navController,
        startDestination = CraftExpressDestination.Library.route,
        enterTransition = {
            slideInHorizontally(
                animationSpec = tween(durationMillis = 240, easing = NavStandardEasing),
                initialOffsetX = { fullWidth -> (fullWidth * 0.25f).toInt() },
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = 190,
                    delayMillis = 50,
                    easing = LinearOutSlowInEasing,
                ),
            )
        },
        exitTransition = {
            slideOutHorizontally(
                animationSpec = tween(durationMillis = 240, easing = NavStandardEasing),
                targetOffsetX = { fullWidth -> -(fullWidth * 0.15f).toInt() },
            ) + fadeOut(
                animationSpec = tween(durationMillis = 110, easing = FastOutLinearInEasing),
            )
        },
        popEnterTransition = {
            slideInHorizontally(
                animationSpec = tween(durationMillis = 220, easing = NavStandardEasing),
                initialOffsetX = { fullWidth -> -(fullWidth * 0.15f).toInt() },
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = 170,
                    delayMillis = 50,
                    easing = LinearOutSlowInEasing,
                ),
            )
        },
        popExitTransition = {
            slideOutHorizontally(
                animationSpec = tween(durationMillis = 220, easing = NavStandardEasing),
                targetOffsetX = { fullWidth -> (fullWidth * 0.25f).toInt() },
            ) + fadeOut(
                animationSpec = tween(durationMillis = 110, easing = FastOutLinearInEasing),
            )
        },
        predictivePopEnterTransition = { _ ->
            slideInHorizontally(
                animationSpec = tween(durationMillis = 220, easing = NavStandardEasing),
                initialOffsetX = { fullWidth -> -(fullWidth * 0.15f).toInt() },
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = 170,
                    delayMillis = 50,
                    easing = LinearOutSlowInEasing,
                ),
            )
        },
        predictivePopExitTransition = { _ ->
            slideOutHorizontally(
                animationSpec = tween(durationMillis = 220, easing = NavStandardEasing),
                targetOffsetX = { fullWidth -> (fullWidth * 0.25f).toInt() },
            ) + fadeOut(
                animationSpec = tween(durationMillis = 110, easing = FastOutLinearInEasing),
            )
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        composable(route = CraftExpressDestination.Library.route) {
            val isTransitioning by remember(transition) {
                derivedStateOf { transition.currentState != transition.targetState }
            }
            LibraryScreen(
                viewModel = libraryViewModel,
                onPhotoClick = onOpenPhotoFromLibrary,
                onSettingsClick = onOpenSettings,
                newFloatingBarEnabled = themeSettings.newFloatingBarEnabled,
                hardwareAccelerationEnabled = themeSettings.hardwareAccelerationEnabled,
                isTransitioning = isTransitioning,
            )
        }

        composable(route = CraftExpressDestination.Settings.route) {
            SettingsScreen(
                themeSettingsRepository = appContainer.themeSettingsRepository,
                onNavigateBack = onNavigateBack,
                onOpenAbout = onOpenAbout,
            )
        }

        composable(route = CraftExpressDestination.About.route) {
            AboutScreen(
                onNavigateBack = onNavigateBack,
            )
        }

        composable(
            route = CraftExpressDestination.PhotoDetail.route,
            arguments = listOf(
                navArgument(CraftExpressDestination.ARG_PHOTO_ID) {
                    type = NavType.StringType
                },
            ),
        ) { backStackEntry ->
            val encodedId = backStackEntry.arguments?.getString(CraftExpressDestination.ARG_PHOTO_ID).orEmpty()
            val photoId = Uri.decode(encodedId)
            val viewerCollectionIds = remember(photoId) {
                libraryViewModel.currentViewerPhotoIdsSnapshot()
            }
            val detailViewModel: PhotoDetailViewModel = viewModel(
                factory = PhotoDetailViewModel.Factory(
                    photoId = photoId,
                    repository = appContainer.photoLibraryRepository,
                    editSessionRepository = appContainer.editSessionRepository,
                    editingPipeline = appContainer.photoEditingEngine,
                    subjectMaskEngine = appContainer.subjectMaskEngine,
                    interactiveObjectMaskEngine = appContainer.interactiveObjectMaskEngine,
                    faceLandmarkEngine = appContainer.faceLandmarkEngine,
                    depthEstimationEngine = appContainer.depthEstimationEngine,
                    favoritesRepository = appContainer.favoritesRepository,
                    collectionPhotoIds = viewerCollectionIds,
                ),
            )

            PhotoDetailScreen(
                viewModel = detailViewModel,
                onNavigateBack = onNavigateBack,
                onEditClick = onOpenEditorFromDetail,
                onPhotoRemoved = onPhotoRemovedFromDetail,
            )
        }

        composable(
            route = CraftExpressDestination.PhotoEditor.route,
            arguments = listOf(
                navArgument(CraftExpressDestination.ARG_PHOTO_ID) {
                    type = NavType.StringType
                },
                navArgument(CraftExpressDestination.ARG_EXTERNAL_EDIT) {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { backStackEntry ->
            val encodedId = backStackEntry.arguments?.getString(CraftExpressDestination.ARG_PHOTO_ID).orEmpty()
            val photoId = Uri.decode(encodedId)
            val isExternalEdit = backStackEntry.arguments?.getBoolean(CraftExpressDestination.ARG_EXTERNAL_EDIT) == true
            val editorViewModel: PhotoEditorViewModel = viewModel(
                factory = PhotoEditorViewModel.Factory(
                    photoId = photoId,
                    photoLibraryRepository = appContainer.photoLibraryRepository,
                    editSessionRepository = appContainer.editSessionRepository,
                    editingPipeline = appContainer.photoEditingEngine,
                    exportPipeline = appContainer.photoExportEngine,
                    presetRepository = appContainer.presetRepository,
                    subjectMaskEngine = appContainer.subjectMaskEngine,
                    interactiveObjectMaskEngine = appContainer.interactiveObjectMaskEngine,
                    faceLandmarkEngine = appContainer.faceLandmarkEngine,
                    depthEstimationEngine = appContainer.depthEstimationEngine,
                    referenceColorExtractor = appContainer::extractReferenceColorStats,
                    draftThumbnailStore = appContainer.draftThumbnailStore,
                    backgroundScope = appContainer.backgroundWorkScope,
                    themeSettingsRepository = appContainer.themeSettingsRepository,
                    isExternalEdit = isExternalEdit,
                    previewMaxEdgePx = appContainer.deviceProfile.settledPreviewMaxEdgePx,
                ),
            )

            // Keep the Photo Editor anchored in the neutral #111112 Darkroom palette
            // even when Light or Wallpaper Dynamic Color is selected for the App Shell.
            val isTransitioning by remember(transition) {
                derivedStateOf { transition.currentState != transition.targetState }
            }
            CraftExpressTheme(forceDarkroomNeutral = true) {
                PhotoEditorScreen(
                    viewModel = editorViewModel,
                    onNavigateBack = onNavigateBack,
                    newFloatingBarEnabled = themeSettings.newFloatingBarEnabled,
                    hardwareAccelerationEnabled = themeSettings.hardwareAccelerationEnabled,
                    isTransitioning = isTransitioning,
                    isExternalEdit = isExternalEdit,
                    onReturnExternalEditResult = onCompleteExternalEdit,
                )
            }
        }
    }

        if (isImportingExternal) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                tonalElevation = 4.dp,
                modifier = Modifier.align(Alignment.Center),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .padding(20.dp)
                        .size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
