package com.craftexpress.app.ui.library

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import android.graphics.Bitmap
import android.os.Build
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import coil3.request.crossfade
import coil3.size.Precision
import com.craftexpress.app.R
import com.craftexpress.app.data.PhotoAlbum
import com.craftexpress.app.data.PhotoFilter
import com.craftexpress.app.data.PhotoSortOrder
import com.craftexpress.app.data.model.ImportResult
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.editing.persistence.DraftThumbnailInfo
import com.craftexpress.app.ui.theme.CraftExpressTheme
import com.craftexpress.app.ui.theme.bounceScale
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val LIBRARY_THUMBNAIL_DECODE_PX = 320

internal fun libraryThumbnailCacheKey(uri: String): String =
    "craftexpress_thumb_${LIBRARY_THUMBNAIL_DECODE_PX}_$uri"

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onPhotoClick: (String, List<String>) -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    newFloatingBarEnabled: Boolean = true,
    hardwareAccelerationEnabled: Boolean = true,
    isTransitioning: Boolean = false,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val currentResources by rememberUpdatedState(LocalResources.current)

    LifecycleResumeEffect(viewModel) {
        viewModel.refreshEditedIds()
        onPauseOrDispose {}
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        viewModel.onPhotosPicked(uris.map { it.toString() })
    }

    val launchPicker: () -> Unit = remember(photoPickerLauncher) {
        {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        }
    }
    val onSinglePhotoClick: (String) -> Unit = remember(onPhotoClick) {
        { id: String -> onPhotoClick(id, listOf(id)) }
    }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            when (message) {
                is LibraryMessage.ImportSummary -> {
                    val text = formatImportMessage(currentResources, message.result)
                    if (text != null) {
                        snackbarHostState.showSnackbar(
                            message = text,
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
                is LibraryMessage.PhotoRemoved -> {
                    val result = snackbarHostState.showSnackbar(
                        message = currentResources.getString(R.string.library_photo_removed),
                        actionLabel = currentResources.getString(R.string.library_undo),
                        duration = SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.onUndoRemove(message.photo)
                    }
                }
                LibraryMessage.ImportFailed -> {
                    snackbarHostState.showSnackbar(
                        message = currentResources.getString(R.string.library_import_failed),
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    LibraryScreenContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onImportClick = launchPicker,
        onRetryClick = viewModel::onRetryLoad,
        onToggleGridDensity = viewModel::onToggleGridDensity,
        onPhotoClick = onSinglePhotoClick,
        onPhotoInCollectionClick = onPhotoClick,
        selectedTab = selectedTab,
        onSelectTab = viewModel::onSelectTab,
        onSelectFilter = viewModel::onSelectFilter,
        onSelectSortOrder = viewModel::onSelectSortOrder,
        onOpenAlbum = viewModel::onOpenAlbum,
        onCloseAlbum = viewModel::onCloseAlbum,
        onSettingsClick = onSettingsClick,
        newFloatingBarEnabled = newFloatingBarEnabled,
        hardwareAccelerationEnabled = hardwareAccelerationEnabled,
        isTransitioning = isTransitioning,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreenContent(
    uiState: LibraryScreenState,
    snackbarHostState: SnackbarHostState,
    onImportClick: () -> Unit,
    onRetryClick: () -> Unit,
    onToggleGridDensity: () -> Unit,
    onPhotoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectedTab: LibraryTab = (uiState as? LibraryScreenState.Content)?.selectedTab ?: LibraryTab.PHOTOS,
    onSelectTab: (LibraryTab) -> Unit = {},
    onSelectFilter: (PhotoFilter) -> Unit = {},
    onSelectSortOrder: (PhotoSortOrder) -> Unit = {},
    onOpenAlbum: (String) -> Unit = {},
    onCloseAlbum: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onPhotoInCollectionClick: (String, List<String>) -> Unit = { id, _ -> onPhotoClick(id) },
    newFloatingBarEnabled: Boolean = true,
    hardwareAccelerationEnabled: Boolean = true,
    isTransitioning: Boolean = false,
) {
    val contentState = uiState as? LibraryScreenState.Content
    val selectedAlbum = contentState?.selectedAlbum
    var showSortMenu by rememberSaveable { mutableStateOf(false) }
    val onOpenSortMenu = remember { { showSortMenu = true } }
    val onDismissSortMenu = remember { { showSortMenu = false } }

    BackHandler(enabled = selectedAlbum != null) {
        onCloseAlbum()
    }

    val showingPhotoGrid = contentState != null && when (selectedTab) {
        LibraryTab.PHOTOS -> contentState.photos.isNotEmpty()
        LibraryTab.ALBUMS -> selectedAlbum != null && selectedAlbum.photos.isNotEmpty()
        LibraryTab.EXPORTED -> contentState.exportedPhotos.isNotEmpty()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
        ),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = 84.dp),
            )
        },
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                        actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    navigationIcon = {
                        if (selectedAlbum != null) {
                            val backInteraction = remember { MutableInteractionSource() }
                            IconButton(
                                onClick = onCloseAlbum,
                                interactionSource = backInteraction,
                                modifier = Modifier
                                    .bounceScale(backInteraction)
                                    .testTag("album_back_button"),
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_arrow_back),
                                    contentDescription = stringResource(id = R.string.detail_back_content_description),
                                )
                            }
                        }
                    },
                    title = {
                        if (selectedAlbum != null) {
                            Column {
                                Text(
                                    text = selectedAlbum.name,
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = pluralStringResource(
                                        id = R.plurals.library_photo_count,
                                        count = selectedAlbum.photoCount,
                                        selectedAlbum.photoCount,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_craftexpress_mark),
                                    contentDescription = stringResource(id = R.string.app_mark_content_description),
                                    modifier = Modifier.size(26.dp),
                                )
                                Column {
                                    Text(
                                        text = stringResource(id = R.string.app_name),
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                    if (contentState != null) {
                                        val subtitleText = when (selectedTab) {
                                            LibraryTab.PHOTOS -> pluralStringResource(
                                                id = R.plurals.library_photo_count,
                                                count = contentState.photos.size,
                                                contentState.photos.size,
                                            )
                                            LibraryTab.ALBUMS -> pluralStringResource(
                                                id = R.plurals.albums_count_subtitle,
                                                count = contentState.albums.size,
                                                contentState.albums.size,
                                            )
                                            LibraryTab.EXPORTED -> pluralStringResource(
                                                id = R.plurals.exported_count_subtitle,
                                                count = contentState.exportedPhotos.size,
                                                contentState.exportedPhotos.size,
                                            )
                                        }
                                        Text(
                                            text = subtitleText,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    },
                    actions = {
                        if (contentState != null && (selectedTab != LibraryTab.ALBUMS || selectedAlbum != null)) {
                            Box {
                                val sortInteraction = remember { MutableInteractionSource() }
                                IconButton(
                                    onClick = onOpenSortMenu,
                                    interactionSource = sortInteraction,
                                    modifier = Modifier
                                        .bounceScale(sortInteraction)
                                        .testTag("library_sort_button"),
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_sort),
                                        contentDescription = stringResource(id = R.string.library_sort_content_description),
                                    )
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = onDismissSortMenu,
                                ) {
                                    PhotoSortOrder.entries.forEach { order ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = stringResource(id = sortOrderLabelRes(order)),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                )
                                            },
                                            trailingIcon = {
                                                if (contentState.sortOrder == order) {
                                                    Icon(
                                                        painter = painterResource(id = R.drawable.ic_check),
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                            },
                                            onClick = {
                                                showSortMenu = false
                                                onSelectSortOrder(order)
                                            },
                                            modifier = Modifier.testTag("sort_option_${order.key}"),
                                        )
                                    }
                                }
                            }
                        }
                        if (showingPhotoGrid) {
                            val isCompact = contentState.gridDensity == GridDensity.Compact
                            val gridInteraction = remember { MutableInteractionSource() }
                            IconButton(
                                onClick = onToggleGridDensity,
                                interactionSource = gridInteraction,
                                modifier = Modifier.bounceScale(gridInteraction),
                            ) {
                                Icon(
                                    painter = painterResource(
                                        id = if (isCompact) {
                                            R.drawable.ic_grid_comfortable
                                        } else {
                                            R.drawable.ic_grid_compact
                                        },
                                    ),
                                    contentDescription = stringResource(
                                        id = if (isCompact) {
                                            R.string.library_grid_switch_to_comfortable
                                        } else {
                                            R.string.library_grid_switch_to_compact
                                        },
                                    ),
                                )
                            }
                        }
                        val settingsInteraction = remember { MutableInteractionSource() }
                        IconButton(
                            onClick = onSettingsClick,
                            interactionSource = settingsInteraction,
                            modifier = Modifier
                                .bounceScale(settingsInteraction)
                                .testTag("library_settings_button"),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_settings),
                                contentDescription = stringResource(id = R.string.library_settings_content_description),
                            )
                        }
                    },
                )
                if (contentState != null && contentState.isImporting) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainer,
                    )
                }
            }
        },
    ) { innerPadding ->
        var isFirstFrameSettled by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            isFirstFrameSettled = true
        }
        val showFloatingNav = selectedAlbum == null &&
            uiState !is LibraryScreenState.Loading &&
            uiState !is LibraryScreenState.Error
        val useLiquidBackdrop = isFirstFrameSettled &&
            showFloatingNav &&
            newFloatingBarEnabled &&
            hardwareAccelerationEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val libraryBackdrop = if (useLiquidBackdrop) rememberLayerBackdrop() else null

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { clip = true }
                    .then(
                        if (libraryBackdrop != null) {
                            Modifier.layerBackdrop(libraryBackdrop)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                when (uiState) {
                    LibraryScreenState.Loading -> LibraryLoadingState()
                    LibraryScreenState.Empty -> when (selectedTab) {
                        LibraryTab.PHOTOS -> LibraryEmptyState(onImportClick = onImportClick)
                        LibraryTab.ALBUMS -> AlbumsEmptyState()
                        LibraryTab.EXPORTED -> ExportedEmptyState()
                    }
                    is LibraryScreenState.Error -> LibraryErrorState(
                        message = uiState.message,
                        onRetryClick = onRetryClick,
                    )
                    is LibraryScreenState.Content -> when (selectedTab) {
                        LibraryTab.PHOTOS -> PhotosTabContent(
                            state = uiState,
                            onSelectFilter = onSelectFilter,
                            onPhotoClick = onPhotoInCollectionClick,
                        )
                        LibraryTab.ALBUMS -> AlbumsTabContent(
                            state = uiState,
                            onOpenAlbum = onOpenAlbum,
                            onPhotoClick = onPhotoInCollectionClick,
                        )
                        LibraryTab.EXPORTED -> ExportedTabContent(
                            state = uiState,
                            onPhotoClick = onPhotoInCollectionClick,
                        )
                    }
                }
            }

            if (contentState != null && selectedTab == LibraryTab.PHOTOS && selectedAlbum == null) {
                FloatingActionButton(
                    onClick = onImportClick,
                    shape = RoundedCornerShape(16.dp),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 16.dp, bottom = if (newFloatingBarEnabled) 92.dp else 80.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_add_photo),
                        contentDescription = stringResource(id = R.string.library_import_content_description),
                    )
                }
            }

            if (showFloatingNav) {
                if (newFloatingBarEnabled) {
                    FloatingLibraryNavBar(
                        selectedTab = selectedTab,
                        onSelectTab = onSelectTab,
                        backdrop = libraryBackdrop,
                        isTransitioning = isTransitioning,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                    )
                } else {
                    ClassicDockedLibraryNavBar(
                        selectedTab = selectedTab,
                        onSelectTab = onSelectTab,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingLibraryNavBar(
    selectedTab: LibraryTab,
    onSelectTab: (LibraryTab) -> Unit,
    backdrop: LayerBackdrop? = null,
    isTransitioning: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val glassContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
        alpha = if (isDark) 0.72f else 0.78f,
    )
    val backdropTintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
        alpha = if (isDark) 0.42f else 0.48f,
    )
    val rimBrush = remember(isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = if (isDark) 0.28f else 0.78f),
                Color.White.copy(alpha = if (isDark) 0.06f else 0.16f),
            ),
        )
    }
    val capsuleBaseAlpha = if (isDark) 0.78f else 0.88f
    val capsuleColor = MaterialTheme.colorScheme.secondaryContainer
    val currentSelectedTab by rememberUpdatedState(selectedTab)
    val currentOnSelectTab by rememberUpdatedState(onSelectTab)
    val isTransitioningState = rememberUpdatedState(isTransitioning)
    val barScope = rememberCoroutineScope()
    val pressAnim = remember { Animatable(0f) }
    val isScrubbingRef = remember { AtomicBoolean(false) }
    val selectedIndexAnim = remember { Animatable(selectedTab.ordinal.toFloat()) }
    LaunchedEffect(selectedTab) {
        if (!isScrubbingRef.get()) {
            selectedIndexAnim.animateTo(
                targetValue = selectedTab.ordinal.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.68f,
                    stiffness = 310f,
                ),
            )
        }
    }

    val barWidth = 296.dp
    val barHeight = 62.dp
    val innerPadding = 5.dp
    val dropletHeight = barHeight - innerPadding * 2
    val tabCount = LibraryTab.entries.size.coerceAtLeast(1)
    val slotWidthDp = (barWidth - innerPadding * 2) / tabCount

    val circleShapeProvider = remember { { CircleShape } }
    val baseEffects: com.kyant.backdrop.BackdropEffectScope.() -> Unit = remember {
        {
            vibrancy()
            blur(12.dp.toPx())
            if (!isTransitioningState.value) {
                lens(
                    refractionHeight = 10.dp.toPx(),
                    refractionAmount = 18.dp.toPx(),
                )
            }
        }
    }
    val baseOnDrawSurface: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = remember(backdropTintColor) {
        { drawRect(backdropTintColor) }
    }
    val dropletLayerBlock: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit = remember {
        {
            val p = pressAnim.value
            val speedFrac = (abs(selectedIndexAnim.velocity) / 14f).coerceIn(0f, 1f)
            scaleX = ((1f + 0.06f * p) * (1f + 0.03f * speedFrac)).coerceAtMost(1.08f)
            scaleY = ((1f + 0.08f * p) * (1f - 0.02f * speedFrac)).coerceAtMost(1.08f)
        }
    }
    val dropletEffects: com.kyant.backdrop.BackdropEffectScope.() -> Unit = remember {
        {
            val p = pressAnim.value
            vibrancy()
            blur((4.dp + 2.dp * p).toPx())
            if (!isTransitioningState.value) {
                lens(
                    refractionHeight = (8.dp + 10.dp * p).toPx(),
                    refractionAmount = (14.dp + 24.dp * p).toPx(),
                    depthEffect = p > 0.05f,
                    chromaticAberration = p > 0.15f,
                )
            }
        }
    }
    val dropletHighlight: () -> Highlight? = remember(isDark) {
        {
            val p = pressAnim.value
            Highlight.Default.copy(
                width = 0.75.dp + 0.75.dp * p,
                alpha = (if (isDark) 0.35f + 0.55f * p else 0.55f + 0.40f * p).coerceIn(0f, 1f),
            )
        }
    }
    val dropletOnDrawSurface: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = remember(
        capsuleColor,
        capsuleBaseAlpha,
        isDark,
    ) {
        {
            val p = pressAnim.value
            drawRect(
                capsuleColor.copy(
                    alpha = (capsuleBaseAlpha * (1f - 0.52f * p)).coerceIn(0.16f, 0.90f),
                ),
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(
                            alpha = (if (isDark) 0.14f + 0.28f * p else 0.32f + 0.38f * p)
                                .coerceIn(0f, 1f),
                        ),
                        Color.Transparent,
                    ),
                    startY = 0f,
                    endY = size.height * 0.6f,
                ),
            )
            val strokePx = (1.dp + 0.5.dp * p).toPx()
            val halfStroke = strokePx * 0.5f
            val radius = size.height / 2f
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(
                            alpha = (if (isDark) 0.28f + 0.52f * p else 0.68f + 0.30f * p)
                                .coerceIn(0f, 1f),
                        ),
                        Color.White.copy(alpha = 0.08f * p),
                    ),
                ),
                topLeft = Offset(halfStroke, halfStroke),
                size = Size(
                    (size.width - strokePx).coerceAtLeast(0f),
                    (size.height - strokePx).coerceAtLeast(0f),
                ),
                cornerRadius = CornerRadius(radius, radius),
                style = Stroke(width = strokePx),
            )
        }
    }

    Box(
        modifier = modifier
            .width(barWidth)
            .height(barHeight)
            .clip(CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    barScope.launch {
                        pressAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = spring(dampingRatio = 0.60f, stiffness = 320f),
                        )
                    }
                    val startX = down.position.x
                    var isScrubbing = false
                    val padPx = innerPadding.toPx()
                    val slotW = (size.width - padPx * 2f).coerceAtLeast(1f) / tabCount
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val activeChange = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull { it.pressed }
                            if (activeChange == null || !activeChange.pressed) break
                            val currentX = activeChange.position.x
                            if (!isScrubbing && abs(currentX - startX) > viewConfiguration.touchSlop) {
                                isScrubbing = true
                                isScrubbingRef.set(true)
                            }
                            if (isScrubbing) {
                                activeChange.consume()
                                val targetSlot = ((currentX - padPx) / slotW - 0.5f)
                                    .coerceIn(0f, (tabCount - 1).toFloat())
                                barScope.launch {
                                    selectedIndexAnim.snapTo(targetSlot)
                                }
                                val hoveredIdx = ((currentX - padPx) / slotW)
                                    .toInt()
                                    .coerceIn(0, tabCount - 1)
                                if (hoveredIdx != currentSelectedTab.ordinal) {
                                    currentOnSelectTab(LibraryTab.entries[hoveredIdx])
                                }
                            }
                        }
                    } finally {
                        val wasScrubbing = isScrubbingRef.getAndSet(false)
                        barScope.launch {
                            pressAnim.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.60f, stiffness = 320f),
                            )
                        }
                        if (wasScrubbing) {
                            barScope.launch {
                                selectedIndexAnim.animateTo(
                                    targetValue = currentSelectedTab.ordinal.toFloat(),
                                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 310f),
                                )
                            }
                        }
                    }
                }
            }
            .testTag("library_bottom_nav"),
    ) {
        // Layer 1: Base glass pill (shadow = null avoids second Mali offscreen pass).
        if (backdrop != null) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = circleShapeProvider,
                        effects = baseEffects,
                        shadow = null,
                        onDrawSurface = baseOnDrawSurface,
                    ),
            )
        } else {
            Surface(
                shape = CircleShape,
                color = glassContainerColor,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                border = BorderStroke(1.dp, rimBrush),
                modifier = Modifier.matchParentSize(),
            ) {}
        }

        // Subtle inner top sheen inside base pill
        Spacer(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .drawBehind {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (isDark) 0.08f else 0.28f),
                                Color.Transparent,
                            ),
                            startY = 0f,
                            endY = size.height * 0.55f,
                        ),
                    )
                },
        )

        // Layer 2: Magnifying iOS 26 selection droplet placed at live layout coords before drawBackdrop.
        val dropletPlacementModifier = Modifier
            .align(Alignment.CenterStart)
            .size(width = slotWidthDp, height = dropletHeight)
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val padPx = innerPadding.toPx()
                val slotPx = slotWidthDp.toPx()
                val maxX = (barWidth.toPx() - padPx - slotPx).coerceAtLeast(padPx)
                val x = (padPx + selectedIndexAnim.value * slotPx).coerceIn(padPx, maxX).roundToInt()
                layout(placeable.width, placeable.height) {
                    placeable.place(x, 0)
                }
            }
        if (backdrop != null) {
            Box(
                modifier = dropletPlacementModifier.drawBackdrop(
                    backdrop = backdrop,
                    shape = circleShapeProvider,
                    shadow = null,
                    layerBlock = dropletLayerBlock,
                    effects = dropletEffects,
                    highlight = dropletHighlight,
                    onDrawSurface = dropletOnDrawSurface,
                ),
            )
        } else {
            Box(
                modifier = dropletPlacementModifier
                    .graphicsLayer {
                        val p = pressAnim.value
                        val speedFrac = (abs(selectedIndexAnim.velocity) / 14f).coerceIn(0f, 1f)
                        scaleX = ((1f + 0.06f * p) * (1f + 0.03f * speedFrac)).coerceAtMost(1.08f)
                        scaleY = ((1f + 0.08f * p) * (1f - 0.02f * speedFrac)).coerceAtMost(1.08f)
                    }
                    .drawBehind {
                        val p = pressAnim.value
                        val radius = size.height / 2f
                        drawRoundRect(
                            color = capsuleColor.copy(
                                alpha = (capsuleBaseAlpha * (1f - 0.36f * p)).coerceIn(0.32f, 0.90f),
                            ),
                            cornerRadius = CornerRadius(radius, radius),
                        )
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(
                                        alpha = (if (isDark) 0.12f + 0.24f * p else 0.28f + 0.34f * p)
                                            .coerceIn(0f, 1f),
                                    ),
                                    Color.Transparent,
                                ),
                                startY = 0f,
                                endY = size.height * 0.6f,
                            ),
                            cornerRadius = CornerRadius(radius, radius),
                        )
                        val strokePx = (1.dp + 0.5.dp * p).toPx()
                        val halfStroke = strokePx * 0.5f
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(
                                        alpha = (if (isDark) 0.24f + 0.48f * p else 0.65f + 0.32f * p)
                                            .coerceIn(0f, 1f),
                                    ),
                                    Color.White.copy(alpha = 0.08f * p),
                                ),
                            ),
                            topLeft = Offset(halfStroke, halfStroke),
                            size = Size(
                                (size.width - strokePx).coerceAtLeast(0f),
                                (size.height - strokePx).coerceAtLeast(0f),
                            ),
                            cornerRadius = CornerRadius(radius, radius),
                            style = Stroke(width = strokePx),
                        )
                    },
            )
        }

        // Layer 3: Tab labels and icons
        Row(
            modifier = Modifier
                .matchParentSize()
                .padding(innerPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LibraryTab.entries.forEach { tab ->
                FloatingNavTabItem(
                    tab = tab,
                    selected = selectedTab == tab,
                    onSelectTab = onSelectTab,
                    useMagnifyFeedback = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (backdrop != null) {
            Spacer(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        val radius = size.height / 2f
                        val strokePx = 1.dp.toPx()
                        val halfStroke = strokePx * 0.5f
                        drawRoundRect(
                            brush = rimBrush,
                            topLeft = Offset(halfStroke, halfStroke),
                            size = Size(
                                (size.width - strokePx).coerceAtLeast(0f),
                                (size.height - strokePx).coerceAtLeast(0f),
                            ),
                            cornerRadius = CornerRadius(radius, radius),
                            style = Stroke(width = strokePx),
                        )
                    },
            )
        }
    }
}

@Composable
private fun ClassicDockedLibraryNavBar(
    selectedTab: LibraryTab,
    onSelectTab: (LibraryTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        modifier = modifier.testTag("library_bottom_nav"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LibraryTab.entries.forEach { tab ->
                    FloatingNavTabItem(
                        tab = tab,
                        selected = selectedTab == tab,
                        onSelectTab = onSelectTab,
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (selectedTab == tab) {
                                    Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MaterialTheme.colorScheme.secondaryContainer)
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingNavTabItem(
    tab: LibraryTab,
    selected: Boolean,
    onSelectTab: (LibraryTab) -> Unit,
    useMagnifyFeedback: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val onClick = remember(tab, onSelectTab) { { onSelectTab(tab) } }
    val interactionSource = remember { MutableInteractionSource() }
    val pressScaleModifier = if (useMagnifyFeedback) {
        val pressed by interactionSource.collectIsPressedAsState()
        val liftScale = animateFloatAsState(
            targetValue = if (pressed) 1.06f else 1f,
            animationSpec = spring(
                dampingRatio = 0.60f,
                stiffness = 460f,
            ),
            label = "floatingNavItemLift",
        )
        Modifier.graphicsLayer {
            val s = liftScale.value
            scaleX = s
            scaleY = s
        }
    } else {
        Modifier.bounceScale(interactionSource = interactionSource, pressedScale = 0.94f)
    }

    Column(
        modifier = modifier
            .then(pressScaleModifier)
            .clip(CircleShape)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                role = Role.Tab,
            )
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .testTag(tabTestTag(tab)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(id = tabIconRes(tab)),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(id = tabLabelRes(tab)),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PhotosTabContent(
    state: LibraryScreenState.Content,
    onSelectFilter: (PhotoFilter) -> Unit,
    onPhotoClick: (String, List<String>) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                items = PhotoFilter.entries,
                key = { it.name },
                contentType = { "filter_chip" },
            ) { filter ->
                val onChipClick = remember(filter, onSelectFilter) { { onSelectFilter(filter) } }
                val chipInteraction = remember { MutableInteractionSource() }
                FilterChip(
                    selected = state.selectedFilter == filter,
                    onClick = onChipClick,
                    interactionSource = chipInteraction,
                    label = {
                        Text(
                            text = stringResource(id = filterLabelRes(filter)),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                    modifier = Modifier
                        .bounceScale(chipInteraction)
                        .testTag(filterTestTag(filter)),
                )
            }
        }

        if (state.photos.isEmpty()) {
            val onResetFilter = remember(onSelectFilter) { { onSelectFilter(PhotoFilter.ALL) } }
            FilteredEmptyState(
                filter = state.selectedFilter,
                onResetFilter = onResetFilter,
            )
        } else {
            val collectionIds = remember(state.photos) { state.photos.map { it.id } }
            val onGridPhotoClick = remember(collectionIds, onPhotoClick) {
                { id: String -> onPhotoClick(id, collectionIds) }
            }
            LibraryPhotoGrid(
                photos = state.photos,
                gridDensity = state.gridDensity,
                favoriteIds = state.favoriteIds,
                editedPhotoIds = state.editedPhotoIds,
                draftThumbnails = state.draftThumbnails,
                onPhotoClick = onGridPhotoClick,
            )
        }
    }
}

@Composable
private fun AlbumsTabContent(
    state: LibraryScreenState.Content,
    onOpenAlbum: (String) -> Unit,
    onPhotoClick: (String, List<String>) -> Unit,
) {
    val activeAlbum = state.selectedAlbum
    if (activeAlbum != null) {
        val collectionIds = remember(activeAlbum.photos) { activeAlbum.photos.map { it.id } }
        val onGridPhotoClick = remember(collectionIds, onPhotoClick) {
            { id: String -> onPhotoClick(id, collectionIds) }
        }
        LibraryPhotoGrid(
            photos = activeAlbum.photos,
            gridDensity = state.gridDensity,
            favoriteIds = state.favoriteIds,
            editedPhotoIds = state.editedPhotoIds,
            draftThumbnails = state.draftThumbnails,
            onPhotoClick = onGridPhotoClick,
        )
    } else if (state.albums.isEmpty()) {
        AlbumsEmptyState()
    } else {
        val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 156.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("albums_grid"),
            contentPadding = PaddingValues(
                start = 12.dp,
                top = 12.dp,
                end = 12.dp,
                bottom = navBottomPadding + 104.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(
                items = state.albums,
                key = { it.id },
                contentType = { "album_card" },
            ) { album ->
                AlbumCard(
                    album = album,
                    onOpenAlbum = onOpenAlbum,
                )
            }
        }
    }
}

@Composable
private fun AlbumCard(
    album: PhotoAlbum,
    onOpenAlbum: (String) -> Unit,
) {
    val context = LocalContext.current
    val onClick = remember(album.id, onOpenAlbum) { { onOpenAlbum(album.id) } }
    val coverRequest = remember(album.coverPhoto.uri, context) {
        ImageRequest.Builder(context)
            .data(album.coverPhoto.uri)
            .size(LIBRARY_THUMBNAIL_DECODE_PX)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowHardware(true)
            .crossfade(false)
            .memoryCacheKey(libraryThumbnailCacheKey(album.coverPhoto.uri))
            .build()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .testTag("album_card_${album.id}"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = coverRequest,
                contentDescription = album.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    text = album.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = pluralStringResource(
                    id = R.plurals.library_photo_count,
                    count = album.photoCount,
                    album.photoCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExportedTabContent(
    state: LibraryScreenState.Content,
    onPhotoClick: (String, List<String>) -> Unit,
) {
    if (state.exportedPhotos.isEmpty()) {
        ExportedEmptyState()
    } else {
        val collectionIds = remember(state.exportedPhotos) { state.exportedPhotos.map { it.id } }
        val onGridPhotoClick = remember(collectionIds, onPhotoClick) {
            { id: String -> onPhotoClick(id, collectionIds) }
        }
        LibraryPhotoGrid(
            photos = state.exportedPhotos,
            gridDensity = state.gridDensity,
            favoriteIds = state.favoriteIds,
            editedPhotoIds = state.editedPhotoIds,
            draftThumbnails = state.draftThumbnails,
            onPhotoClick = onGridPhotoClick,
        )
    }
}

@Composable
private fun LibraryLoadingState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(id = R.string.library_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LibraryEmptyState(
    onImportClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(start = 32.dp, end = 32.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_craftexpress_mark),
            contentDescription = stringResource(id = R.string.app_mark_content_description),
            modifier = Modifier.size(52.dp),
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(id = R.string.library_empty_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(id = R.string.library_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp),
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onImportClick,
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_add_photo),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(id = R.string.library_import_photos),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun FilteredEmptyState(
    filter: PhotoFilter,
    onResetFilter: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(start = 32.dp, end = 32.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val messageRes = when (filter) {
            PhotoFilter.EDITED -> R.string.library_filter_empty_edited
            PhotoFilter.FAVORITES -> R.string.library_filter_empty_favorites
            PhotoFilter.DRAFTS -> R.string.library_filter_empty_drafts
            PhotoFilter.ALL -> R.string.library_empty_title
        }
        Text(
            text = stringResource(id = messageRes),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(12.dp))
        TextButton(onClick = onResetFilter) {
            Text(text = stringResource(id = R.string.library_show_all_action))
        }
    }
}

@Composable
private fun AlbumsEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(start = 32.dp, end = 32.dp, bottom = 84.dp)
            .testTag("albums_empty_state"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_nav_albums),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(id = R.string.albums_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(id = R.string.albums_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp),
        )
    }
}

@Composable
private fun ExportedEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(start = 32.dp, end = 32.dp, bottom = 84.dp)
            .testTag("exported_empty_state"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_nav_exported),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(id = R.string.exported_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(id = R.string.exported_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp),
        )
    }
}

@Composable
private fun LibraryErrorState(
    message: String,
    onRetryClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(id = R.string.library_error_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = message.ifBlank { stringResource(id = R.string.library_error_unknown) },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp),
        )
        Spacer(modifier = Modifier.height(20.dp))
        OutlinedButton(
            onClick = onRetryClick,
            shape = RoundedCornerShape(8.dp),
        ) {
            Text(
                text = stringResource(id = R.string.library_retry),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun LibraryPhotoGrid(
    photos: List<LibraryPhoto>,
    gridDensity: GridDensity,
    favoriteIds: Set<String>,
    editedPhotoIds: Set<String>,
    draftThumbnails: Map<String, DraftThumbnailInfo>,
    onPhotoClick: (String) -> Unit,
) {
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = gridDensity.minCellSizeDp.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("library_photo_grid"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        contentPadding = PaddingValues(bottom = navBottomPadding + 104.dp),
    ) {
        items(
            items = photos,
            key = { it.id },
            contentType = { "photo_tile" },
        ) { photo ->
            PhotoGridTile(
                photo = photo,
                isFavorite = photo.id in favoriteIds,
                isEdited = photo.id in editedPhotoIds,
                draftThumb = draftThumbnails[photo.id],
                onPhotoClick = onPhotoClick,
            )
        }
    }
}

@Composable
private fun PhotoGridTile(
    photo: LibraryPhoto,
    isFavorite: Boolean,
    isEdited: Boolean,
    draftThumb: DraftThumbnailInfo?,
    onPhotoClick: (String) -> Unit,
) {
    val context = LocalContext.current
    var loadFailed by remember(photo.uri, draftThumb?.filePath) { mutableStateOf(false) }
    val onClick = remember(photo.id, onPhotoClick) { { onPhotoClick(photo.id) } }
    val onImageState = remember(photo.uri, draftThumb?.filePath) {
        { state: AsyncImagePainter.State ->
            val failed = state is AsyncImagePainter.State.Error
            if (loadFailed != failed) {
                loadFailed = failed
            }
        }
    }

    val imageRequest = remember(draftThumb?.filePath, draftThumb?.recipeHash, photo.uri, context) {
        val data: Any = if (draftThumb != null) File(draftThumb.filePath) else photo.uri
        val cacheKey = if (draftThumb != null) {
            "craftexpress_draft_${draftThumb.recipeHash}_${photo.id}"
        } else {
            libraryThumbnailCacheKey(photo.uri)
        }
        ImageRequest.Builder(context)
            .data(data)
            .size(LIBRARY_THUMBNAIL_DECODE_PX)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowHardware(true)
            .crossfade(false)
            .memoryCacheKey(cacheKey)
            .build()
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .testTag("photo_tile_${photo.id}"),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = stringResource(
                id = R.string.library_photo_tile_content_description,
                photo.displayName,
            ),
            contentScale = ContentScale.Crop,
            onState = onImageState,
            modifier = Modifier.fillMaxSize(),
        )
        if (isFavorite && !loadFailed) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_favorite_filled),
                    contentDescription = stringResource(id = R.string.library_favorite_badge_content_description),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
        if (isEdited && !loadFailed) {
            Text(
                text = stringResource(id = R.string.library_draft_badge),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.90f))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
                    .testTag("draft_badge_${photo.id}"),
            )
        }
        if (photo.isExportedCopy && !loadFailed) {
            Text(
                text = stringResource(id = R.string.library_exported_badge),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.78f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if ((photo.isRawDng || photo.dynamicRange.isHdr) && !loadFailed) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (photo.isRawDng) {
                    Text(
                        text = stringResource(id = R.string.library_raw_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                            .testTag("raw_badge_${photo.id}"),
                    )
                }
                if (photo.dynamicRange.isHdr) {
                    Text(
                        text = stringResource(id = R.string.library_hdr_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                            .testTag("hdr_badge_${photo.id}"),
                    )
                }
            }
        }
        if (loadFailed) {
            Icon(
                painter = painterResource(id = R.drawable.ic_broken_image),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

private fun sortOrderLabelRes(order: PhotoSortOrder): Int = when (order) {
    PhotoSortOrder.DATE_TAKEN_DESC -> R.string.library_sort_date_taken_desc
    PhotoSortOrder.DATE_TAKEN_ASC -> R.string.library_sort_date_taken_asc
    PhotoSortOrder.DATE_MODIFIED_DESC -> R.string.library_sort_date_modified_desc
    PhotoSortOrder.SIZE_DESC -> R.string.library_sort_size_desc
    PhotoSortOrder.NAME_ASC -> R.string.library_sort_name_asc
}

private fun filterLabelRes(filter: PhotoFilter): Int = when (filter) {
    PhotoFilter.ALL -> R.string.library_filter_all
    PhotoFilter.EDITED -> R.string.library_filter_edited
    PhotoFilter.FAVORITES -> R.string.library_filter_favorites
    PhotoFilter.DRAFTS -> R.string.library_filter_drafts
}

private fun filterTestTag(filter: PhotoFilter): String = when (filter) {
    PhotoFilter.ALL -> "filter_chip_all"
    PhotoFilter.EDITED -> "filter_chip_edited"
    PhotoFilter.FAVORITES -> "filter_chip_favorites"
    PhotoFilter.DRAFTS -> "filter_chip_drafts"
}

private fun tabLabelRes(tab: LibraryTab): Int = when (tab) {
    LibraryTab.PHOTOS -> R.string.nav_photos
    LibraryTab.ALBUMS -> R.string.nav_albums
    LibraryTab.EXPORTED -> R.string.nav_exported
}

private fun tabIconRes(tab: LibraryTab): Int = when (tab) {
    LibraryTab.PHOTOS -> R.drawable.ic_nav_photos
    LibraryTab.ALBUMS -> R.drawable.ic_nav_albums
    LibraryTab.EXPORTED -> R.drawable.ic_nav_exported
}

private fun tabTestTag(tab: LibraryTab): String = when (tab) {
    LibraryTab.PHOTOS -> "nav_tab_photos"
    LibraryTab.ALBUMS -> "nav_tab_albums"
    LibraryTab.EXPORTED -> "nav_tab_exported"
}

private fun formatImportMessage(
    resources: android.content.res.Resources,
    result: ImportResult,
): String? {
    val skipped = result.duplicateCount + result.failedCount
    return when {
        result.importedCount > 0 && skipped > 0 ->
            resources.getString(R.string.library_imported_with_skipped, result.importedCount, skipped)
        result.importedCount > 0 ->
            resources.getQuantityString(R.plurals.library_imported_count, result.importedCount, result.importedCount)
        result.duplicateCount > 0 && result.failedCount == 0 ->
            resources.getString(R.string.library_import_all_duplicates)
        result.failedCount > 0 ->
            resources.getString(R.string.library_import_failed)
        else -> null
    }
}

@Preview(showBackground = true)
@Composable
private fun LibraryEmptyPreview() {
    CraftExpressTheme {
        LibraryScreenContent(
            uiState = LibraryScreenState.Empty,
            snackbarHostState = remember { SnackbarHostState() },
            onImportClick = {},
            onRetryClick = {},
            onToggleGridDensity = {},
            onPhotoClick = {},
        )
    }
}
