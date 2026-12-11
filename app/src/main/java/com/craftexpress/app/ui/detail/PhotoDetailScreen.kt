package com.craftexpress.app.ui.detail

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.os.Build
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import com.craftexpress.app.R
import com.craftexpress.app.data.PhotoMetadataFormatter
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.color.DisplayColorCapability
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.ui.editor.CroppedImagePreview
import com.craftexpress.app.ui.library.libraryThumbnailCacheKey
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun PhotoDetailScreen(
    viewModel: PhotoDetailViewModel,
    onNavigateBack: () -> Unit,
    onEditClick: (String) -> Unit,
    onPhotoRemoved: (LibraryPhoto) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LifecycleResumeEffect(viewModel) {
        viewModel.refreshEdits()
        onPauseOrDispose {}
    }

    LifecycleStartEffect(viewModel) {
        onStopOrDispose {
            viewModel.onHostStopped()
        }
    }

    LaunchedEffect(uiState) {
        if (uiState is PhotoDetailUiState.NotFound) {
            onNavigateBack()
        }
    }

    PhotoDetailContent(
        uiState = uiState,
        createGpuPreviewEffect = viewModel::createGpuPreviewEffect,
        onNavigateBack = onNavigateBack,
        onPageSettled = viewModel::onPageSettled,
        onToggleFavorite = viewModel::onToggleFavorite,
        onEditClick = onEditClick,
        onConfirmRemove = {
            viewModel.removeFromLibrary { removed ->
                onPhotoRemoved(removed)
            }
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoDetailContent(
    uiState: PhotoDetailUiState,
    createGpuPreviewEffect: (EditAdjustments, Int, Int) -> RenderEffect?,
    onNavigateBack: () -> Unit,
    onEditClick: (String) -> Unit,
    onConfirmRemove: () -> Unit,
    modifier: Modifier = Modifier,
    onPageSettled: (Int) -> Unit = {},
    onToggleFavorite: () -> Unit = {},
) {
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    var showMetadataSheet by rememberSaveable { mutableStateOf(false) }
    var showRemoveDialog by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        when (uiState) {
            PhotoDetailUiState.Loading,
            PhotoDetailUiState.NotFound,
            -> {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(28.dp)
                        .align(Alignment.Center),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            is PhotoDetailUiState.Ready -> {
                val context = LocalContext.current
                val hostActivity = remember(context) { context.findActivity() }
                var imageDecodeFailed by remember(uiState.photo.id) { mutableStateOf(false) }
                val isHdrActive = uiState.photo.dynamicRange.isHdr ||
                    uiState.details?.dynamicRange?.isHdr == true
                DisposableEffect(hostActivity, isHdrActive) {
                    if (hostActivity != null) {
                        DisplayColorCapability.applyHdrHeadroom(hostActivity, isHdrActive)
                    }
                    onDispose {
                        if (hostActivity != null) {
                            DisplayColorCapability.restoreDefaultWindowColorMode(hostActivity)
                        }
                    }
                }
                val isChecking = uiState.isCheckingAvailability
                val isUnavailable = !isChecking && (!uiState.isReadable || imageDecodeFailed)
                val shareUnavailableMessage = stringResource(id = R.string.detail_share_unavailable)
                val onToggleChrome = remember { { chromeVisible = !chromeVisible } }
                val onOpenRemoveDialog = remember { { showRemoveDialog = true } }
                val onOpenMetadataSheet = remember { { showMetadataSheet = true } }
                val onDecodeError = remember { { imageDecodeFailed = true } }
                val onShareClick = remember(uiState.photo, context, shareUnavailableMessage) {
                    {
                        val launched = sharePhoto(context = context, photo = uiState.photo)
                        if (!launched) {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar(
                                    message = shareUnavailableMessage,
                                    duration = SnackbarDuration.Short,
                                )
                            }
                        }
                        Unit
                    }
                }
                val onEditActivePhoto = remember(uiState.photo.id, onEditClick) {
                    { onEditClick(uiState.photo.id) }
                }

                DetailPagerLayer(
                    uiState = uiState,
                    isChecking = isChecking,
                    isUnavailable = isUnavailable,
                    createGpuPreviewEffect = createGpuPreviewEffect,
                    onPageSettled = onPageSettled,
                    onToggleChrome = onToggleChrome,
                    onRemoveClick = onOpenRemoveDialog,
                    onDecodeError = onDecodeError,
                    modifier = Modifier.fillMaxSize(),
                )

                DetailChromeOverlays(
                    chromeVisible = chromeVisible,
                    isChecking = isChecking,
                    isUnavailable = isUnavailable,
                    photo = uiState.photo,
                    details = uiState.details,
                    savedAdjustments = uiState.savedAdjustments,
                    isFavorite = uiState.isFavorite,
                    onNavigateBack = onNavigateBack,
                    onInfoClick = onOpenMetadataSheet,
                    onRemoveClick = onOpenRemoveDialog,
                    onToggleFavorite = onToggleFavorite,
                    onShareClick = onShareClick,
                    onEditClick = onEditActivePhoto,
                    modifier = Modifier.fillMaxSize(),
                )

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 84.dp),
                )

                if (showMetadataSheet) {
                    val details = uiState.details ?: PhotoExifDetails(
                        displayName = uiState.photo.displayName,
                        dimensions = PhotoMetadataFormatter.formatDimensions(
                            uiState.photo.width,
                            uiState.photo.height,
                        ),
                        fileSize = PhotoMetadataFormatter.formatFileSize(uiState.photo.sizeBytes),
                        mimeType = uiState.photo.mimeType,
                        dateTaken = PhotoMetadataFormatter.formatTimestamp(uiState.photo.dateTakenEpochMs),
                        camera = null,
                        focalLength = null,
                        aperture = null,
                        exposureTime = null,
                        iso = null,
                        dynamicRange = uiState.photo.dynamicRange,
                        isRawDng = uiState.photo.isRawDng,
                    )

                    ModalBottomSheet(
                        onDismissRequest = { showMetadataSheet = false },
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        PhotoMetadataSheetContent(details = details)
                    }
                }

                if (showRemoveDialog) {
                    AlertDialog(
                        onDismissRequest = { showRemoveDialog = false },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        title = {
                            Text(
                                text = stringResource(id = R.string.detail_remove_dialog_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        },
                        text = {
                            Text(
                                text = stringResource(id = R.string.detail_remove_dialog_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showRemoveDialog = false
                                    onConfirmRemove()
                                },
                            ) {
                                Text(
                                    text = stringResource(id = R.string.detail_remove_confirm),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showRemoveDialog = false }) {
                                Text(text = stringResource(id = R.string.detail_cancel))
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailPagerLayer(
    uiState: PhotoDetailUiState.Ready,
    isChecking: Boolean,
    isUnavailable: Boolean,
    createGpuPreviewEffect: (EditAdjustments, Int, Int) -> RenderEffect?,
    onPageSettled: (Int) -> Unit,
    onToggleChrome: () -> Unit,
    onRemoveClick: () -> Unit,
    onDecodeError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isPageZoomed by remember { mutableStateOf(false) }
    val pagerState = rememberPagerState(
        initialPage = uiState.currentIndex.coerceIn(0, (uiState.collection.size - 1).coerceAtLeast(0)),
        pageCount = { uiState.collection.size },
    )

    LaunchedEffect(pagerState.settledPage) {
        isPageZoomed = false
        onPageSettled(pagerState.settledPage)
    }

    LaunchedEffect(uiState.currentIndex) {
        val target = uiState.currentIndex.coerceIn(0, (uiState.collection.size - 1).coerceAtLeast(0))
        if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(target)
        }
    }

    Box(modifier = modifier) {
        if (isUnavailable) {
            UnavailablePhotoView(
                onRemoveClick = onRemoveClick,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                userScrollEnabled = !isPageZoomed,
                key = { index -> uiState.collection[index].id },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("detail_horizontal_pager"),
            ) { pageIndex ->
                val pagePhoto = uiState.collection[pageIndex]
                val isActivePage = pagePhoto.id == uiState.photo.id && pageIndex == pagerState.settledPage
                val onZoomLockChanged = remember(isActivePage) {
                    { zoomed: Boolean ->
                        if (isActivePage) {
                            isPageZoomed = zoomed
                        }
                    }
                }
                val onPageDecodeError = remember(isActivePage, onDecodeError) {
                    {
                        if (isActivePage) {
                            onDecodeError()
                        }
                    }
                }

                ZoomablePhotoPage(
                    pagePhoto = pagePhoto,
                    isActivePage = isActivePage,
                    savedAdjustments = if (isActivePage) uiState.savedAdjustments else EditAdjustments.Default,
                    editedPreviewBitmap = if (isActivePage) uiState.editedPreviewBitmap else null,
                    workingColorSpace = uiState.workingColorSpace,
                    createGpuPreviewEffect = createGpuPreviewEffect,
                    onZoomLockChanged = onZoomLockChanged,
                    onToggleChrome = onToggleChrome,
                    onDecodeError = onPageDecodeError,
                )
            }
            if (isChecking) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(28.dp)
                        .align(Alignment.Center),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun DetailChromeOverlays(
    chromeVisible: Boolean,
    isChecking: Boolean,
    isUnavailable: Boolean,
    photo: LibraryPhoto,
    details: PhotoExifDetails?,
    savedAdjustments: EditAdjustments,
    isFavorite: Boolean,
    onNavigateBack: () -> Unit,
    onInfoClick: () -> Unit,
    onRemoveClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShareClick: () -> Unit,
    onEditClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val topAlpha by animateFloatAsState(
        targetValue = if (chromeVisible || isUnavailable) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "detailTopChromeAlpha",
    )
    val bottomAlpha by animateFloatAsState(
        targetValue = if (chromeVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "detailBottomChromeAlpha",
    )

    val baseSummary = details?.toCompactSummary()
        ?: PhotoMetadataFormatter.formatDimensions(photo.width, photo.height)
    val editedBadge = stringResource(id = R.string.detail_edited_badge)
    val exportedBadge = stringResource(id = R.string.detail_exported_badge)
    val statusBadge = when {
        savedAdjustments.hasChanges -> editedBadge
        photo.isExportedCopy -> exportedBadge
        else -> null
    }
    val captionSummary = when {
        statusBadge != null && baseSummary != null -> "$statusBadge · $baseSummary"
        statusBadge != null -> statusBadge
        else -> baseSummary
    }

    Box(modifier = modifier) {
        DetailTopOverlayBar(
            title = photo.displayName,
            onNavigateBack = onNavigateBack,
            onInfoClick = onInfoClick,
            onRemoveClick = onRemoveClick,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .graphicsLayer {
                    alpha = topAlpha
                    translationY = -12.dp.toPx() * (1f - topAlpha)
                },
        )

        if (!isChecking && !isUnavailable) {
            DetailBottomActionBar(
                summary = captionSummary,
                isFavorite = isFavorite,
                onToggleFavorite = onToggleFavorite,
                onShareClick = onShareClick,
                onEditClick = onEditClick,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer {
                        alpha = bottomAlpha
                        translationY = 16.dp.toPx() * (1f - bottomAlpha)
                    },
            )
        }
    }
}

@Composable
private fun ZoomablePhotoPage(
    pagePhoto: LibraryPhoto,
    isActivePage: Boolean,
    savedAdjustments: EditAdjustments,
    editedPreviewBitmap: Bitmap?,
    workingColorSpace: com.craftexpress.app.editing.color.WorkingColorSpace,
    createGpuPreviewEffect: (EditAdjustments, Int, Int) -> RenderEffect?,
    onZoomLockChanged: (Boolean) -> Unit,
    onToggleChrome: () -> Unit,
    onDecodeError: () -> Unit,
) {
    val context = LocalContext.current
    var renderSize by remember(pagePhoto.id) { mutableStateOf(IntSize.Zero) }
    var viewportSize by remember(pagePhoto.id) { mutableStateOf(IntSize.Zero) }
    var zoomScale by remember(pagePhoto.id) { mutableFloatStateOf(1f) }
    var panOffset by remember(pagePhoto.id) { mutableStateOf(Offset.Zero) }
    val isZoomed = zoomScale > 1.01f

    LaunchedEffect(isActivePage) {
        if (!isActivePage) {
            zoomScale = 1f
            panOffset = Offset.Zero
        } else {
            onZoomLockChanged(isZoomed)
        }
    }

    LaunchedEffect(isZoomed, isActivePage) {
        if (isActivePage) {
            onZoomLockChanged(isZoomed)
        }
    }

    val composeEffect = remember(
        isActivePage,
        savedAdjustments,
        workingColorSpace,
        renderSize,
    ) {
        if (
            isActivePage &&
            savedAdjustments.hasTonalOrColorChanges &&
            !savedAdjustments.hasVisionChanges &&
            !savedAdjustments.hasLensBlurChanges &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            createGpuPreviewEffect(
                savedAdjustments,
                renderSize.width,
                renderSize.height,
            )?.asComposeRenderEffect()
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            .pointerInput(pagePhoto.id) {
                detectTapGestures(
                    onTap = { onToggleChrome() },
                    onDoubleTap = {
                        if (zoomScale > 1.05f) {
                            zoomScale = 1f
                            panOffset = Offset.Zero
                        } else {
                            zoomScale = 2.5f
                        }
                    },
                )
            }
            .pointerInput(pagePhoto.id) {
                awaitEachGesture {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount == 0) break

                        if (pressedCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val nextZoom = (zoomScale * zoomChange).coerceIn(1f, 5f)
                            zoomScale = nextZoom
                            panOffset = clampPanOffset(
                                current = panOffset + panChange,
                                zoom = nextZoom,
                                viewportSize = viewportSize,
                            )
                            event.changes.forEach { it.consume() }
                        } else if (pressedCount == 1 && zoomScale > 1.01f) {
                            val panChange = event.calculatePan()
                            if (panChange != Offset.Zero) {
                                panOffset = clampPanOffset(
                                    current = panOffset + panChange,
                                    zoom = zoomScale,
                                    viewportSize = viewportSize,
                                )
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
            }
            .graphicsLayer {
                scaleX = zoomScale
                scaleY = zoomScale
                translationX = panOffset.x
                translationY = panOffset.y
            },
    ) {
        val safeEditedBitmap = editedPreviewBitmap?.takeIf { !it.isRecycled }
        if (
            isActivePage &&
            safeEditedBitmap != null &&
            (
                savedAdjustments.hasTonalOrColorChanges ||
                    savedAdjustments.hasRetouchChanges ||
                    savedAdjustments.hasFaceReshapeChanges ||
                    savedAdjustments.hasMaskingChanges ||
                    savedAdjustments.hasLensBlurChanges
                )
        ) {
            val imageBitmap = remember(safeEditedBitmap) { safeEditedBitmap.asImageBitmap() }
            CroppedImagePreview(
                sourceWidth = safeEditedBitmap.width,
                sourceHeight = safeEditedBitmap.height,
                geometry = savedAdjustments.geometry,
                modifier = Modifier.fillMaxSize(),
            ) { imgModifier ->
                Image(
                    bitmap = imageBitmap,
                    contentDescription = pagePhoto.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = imgModifier,
                )
            }
        } else {
            var resolvedWidth by remember(pagePhoto.id) {
                mutableIntStateOf(pagePhoto.width ?: 0)
            }
            var resolvedHeight by remember(pagePhoto.id) {
                mutableIntStateOf(pagePhoto.height ?: 0)
            }
            val imageRequest = remember(pagePhoto.uri, context) {
                ImageRequest.Builder(context)
                    .data(pagePhoto.uri)
                    .size(VIEWER_MAX_DECODE_PX)
                    .allowHardware(true)
                    .placeholderMemoryCacheKey(libraryThumbnailCacheKey(pagePhoto.uri))
                    .crossfade(false)
                    .build()
            }
            CroppedImagePreview(
                sourceWidth = resolvedWidth,
                sourceHeight = resolvedHeight,
                geometry = savedAdjustments.geometry,
                modifier = Modifier.fillMaxSize(),
            ) { imgModifier ->
                AsyncImage(
                    model = imageRequest,
                    contentDescription = pagePhoto.displayName,
                    contentScale = ContentScale.Fit,
                    onState = { state ->
                        if (state is AsyncImagePainter.State.Error) {
                            onDecodeError()
                        } else if (state is AsyncImagePainter.State.Success) {
                            val intrinsic = state.painter.intrinsicSize
                            if (resolvedWidth <= 0 && intrinsic.width.isFinite() && intrinsic.width > 0f) {
                                resolvedWidth = intrinsic.width.roundToInt()
                            }
                            if (resolvedHeight <= 0 && intrinsic.height.isFinite() && intrinsic.height > 0f) {
                                resolvedHeight = intrinsic.height.roundToInt()
                            }
                        }
                    },
                    modifier = imgModifier
                        .onSizeChanged { renderSize = it }
                        .graphicsLayer {
                            renderEffect = composeEffect
                        },
                )
            }
        }
    }
}

private fun clampPanOffset(
    current: Offset,
    zoom: Float,
    viewportSize: IntSize,
): Offset {
    if (zoom <= 1.01f) return Offset.Zero
    val maxPanX = (viewportSize.width * (zoom - 1f)) * 0.5f
    val maxPanY = (viewportSize.height * (zoom - 1f)) * 0.5f
    return Offset(
        x = current.x.coerceIn(-maxPanX, maxPanX),
        y = current.y.coerceIn(-maxPanY, maxPanY),
    )
}

@Composable
private fun DetailTopOverlayBar(
    title: String,
    onNavigateBack: () -> Unit,
    onInfoClick: () -> Unit,
    onRemoveClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.84f))
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onNavigateBack) {
            Icon(
                painter = painterResource(id = R.drawable.ic_arrow_back),
                contentDescription = stringResource(id = R.string.detail_back_content_description),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
        )
        IconButton(onClick = onInfoClick) {
            Icon(
                painter = painterResource(id = R.drawable.ic_info),
                contentDescription = stringResource(id = R.string.detail_info_content_description),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        IconButton(onClick = onRemoveClick) {
            Icon(
                painter = painterResource(id = R.drawable.ic_delete_outline),
                contentDescription = stringResource(id = R.string.detail_remove_content_description),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

@Composable
private fun DetailBottomActionBar(
    summary: String?,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onShareClick: () -> Unit,
    onEditClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.88f))
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("detail_action_bar"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (summary != null) {
            Text(
                text = summary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(6.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onToggleFavorite,
                modifier = Modifier.testTag("detail_favorite_button"),
            ) {
                Icon(
                    painter = painterResource(
                        id = if (isFavorite) R.drawable.ic_favorite_filled else R.drawable.ic_favorite_outline,
                    ),
                    contentDescription = stringResource(
                        id = if (isFavorite) {
                            R.string.detail_favorite_remove_content_description
                        } else {
                            R.string.detail_favorite_add_content_description
                        },
                    ),
                    tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = stringResource(id = R.string.detail_favorite_action),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }

            TextButton(
                onClick = onShareClick,
                modifier = Modifier.testTag("detail_share_button"),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_share),
                    contentDescription = stringResource(id = R.string.detail_share_content_description),
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = stringResource(id = R.string.detail_share_action),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }

            TextButton(
                onClick = onEditClick,
                modifier = Modifier.testTag("detail_edit_button"),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_tune),
                    contentDescription = stringResource(id = R.string.detail_edit_content_description),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = stringResource(id = R.string.detail_edit_action),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

private fun sharePhoto(
    context: Context,
    photo: LibraryPhoto,
): Boolean = runCatching {
    val uri = photo.uri.toUri()
    val mime = photo.mimeType?.takeIf { it.startsWith("image/") } ?: "image/*"
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(sendIntent, photo.displayName)
    context.startActivity(chooser)
    true
}.getOrDefault(false)

@Composable
private fun UnavailablePhotoView(
    onRemoveClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_broken_image),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(36.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(id = R.string.detail_unavailable_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(id = R.string.detail_unavailable_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 280.dp),
        )
        Spacer(modifier = Modifier.height(20.dp))
        OutlinedButton(
            onClick = onRemoveClick,
            shape = RoundedCornerShape(8.dp),
        ) {
            Text(
                text = stringResource(id = R.string.detail_remove_action),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun PhotoMetadataSheetContent(details: PhotoExifDetails) {
    val formatValue = details.mimeType ?: if (details.isRawDng) {
        stringResource(id = R.string.detail_format_raw_dng)
    } else {
        null
    }
    val rows = buildList {
        add(stringResource(id = R.string.detail_label_file) to details.displayName)
        details.dimensions?.let { add(stringResource(id = R.string.detail_label_dimensions) to it) }
        details.fileSize?.let { add(stringResource(id = R.string.detail_label_size) to it) }
        formatValue?.let { add(stringResource(id = R.string.detail_label_format) to it) }
        details.colorSpace?.let { add(stringResource(id = R.string.detail_label_color_space) to it) }
        add(stringResource(id = R.string.detail_label_dynamic_range) to details.dynamicRange.label)
        details.dateTaken?.let { add(stringResource(id = R.string.detail_label_captured) to it) }
        details.camera?.let { add(stringResource(id = R.string.detail_label_camera) to it) }
        details.focalLength?.let { add(stringResource(id = R.string.detail_label_focal_length) to it) }
        details.aperture?.let { add(stringResource(id = R.string.detail_label_aperture) to it) }
        details.exposureTime?.let { add(stringResource(id = R.string.detail_label_shutter) to it) }
        details.iso?.let { add(stringResource(id = R.string.detail_label_iso) to it) }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp),
    ) {
        Text(
            text = stringResource(id = R.string.detail_info_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(16.dp))
        rows.forEachIndexed { index, (label, value) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 16.dp),
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (index < rows.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

private const val VIEWER_MAX_DECODE_PX = 1600
