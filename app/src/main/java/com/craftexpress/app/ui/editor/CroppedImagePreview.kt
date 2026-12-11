package com.craftexpress.app.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryMath
import kotlin.math.min

/**
 * Renders image [content] inside a viewport fitted to the cropped aspect ratio,
 * applying CraftExpress's canonical non-destructive geometry via hardware
 * `graphicsLayer` transforms without reallocating pixel bitmaps.
 */
@Composable
fun CroppedImagePreview(
    sourceWidth: Int,
    sourceHeight: Int,
    geometry: GeometryAdjustments,
    modifier: Modifier = Modifier,
    viewportOverlay: (@Composable () -> Unit)? = null,
    content: @Composable (Modifier) -> Unit,
) {
    if (sourceWidth <= 0 || sourceHeight <= 0) {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            content(Modifier.fillMaxSize())
            viewportOverlay?.invoke()
        }
        return
    }

    val valid = geometry.validated()
    if (valid.isIdentity) {
        val aspect = sourceWidth.toFloat() / sourceHeight.toFloat()
        BoxWithConstraints(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            val density = LocalDensity.current
            val availW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val availH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val fitScale = min(availW / aspect, availH)
            val viewWDp = with(density) { (aspect * fitScale).coerceAtLeast(1f).toDp() }
            val viewHDp = with(density) { fitScale.coerceAtLeast(1f).toDp() }
            Box(
                modifier = Modifier.size(viewWDp, viewHDp),
                contentAlignment = Alignment.Center,
            ) {
                content(Modifier.fillMaxSize())
                viewportOverlay?.invoke()
            }
        }
        return
    }

    val quarterTurns = valid.normalizedQuarterTurns
    val (baseW, baseH) = GeometryMath.baseDimensions(sourceWidth, sourceHeight, quarterTurns)
    val crop = GeometryMath.constrainCropToRotatedBounds(
        crop = valid.cropRect,
        baseWidth = baseW,
        baseHeight = baseH,
        straightenDegrees = valid.straightenDegrees,
    )
    val outAspect = ((crop.width * baseW.toFloat()) / (crop.height * baseH.toFloat())).coerceAtLeast(1e-3f)

    // Pre-rotate flip flags match Rotate90 -> Flip order in a single graphicsLayer (Scale -> Rotate -> Translate).
    val sourceFlipX = if (quarterTurns % 2 == 1) valid.flipVertical else valid.flipHorizontal
    val sourceFlipY = if (quarterTurns % 2 == 1) valid.flipHorizontal else valid.flipVertical
    val scaleXSign = if (sourceFlipX) -1f else 1f
    val scaleYSign = if (sourceFlipY) -1f else 1f
    val totalRotationDegrees = valid.rotationDegrees.toFloat() + valid.straightenDegrees

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val availW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val availH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val fitScale = min(availW / outAspect, availH)
        val viewW = (outAspect * fitScale).coerceAtLeast(1f)
        val viewH = fitScale.coerceAtLeast(1f)

        val canvasW = viewW / crop.width.coerceAtLeast(1e-3f)
        val canvasH = viewH / crop.height.coerceAtLeast(1e-3f)
        val drawW = if (quarterTurns % 2 == 1) canvasH else canvasW
        val drawH = if (quarterTurns % 2 == 1) canvasW else canvasH

        val translateX = (0.5f - crop.centerX) * canvasW
        val translateY = (0.5f - crop.centerY) * canvasH

        val viewWDp = with(density) { viewW.toDp() }
        val viewHDp = with(density) { viewH.toDp() }
        val drawWDp = with(density) { drawW.toDp() }
        val drawHDp = with(density) { drawH.toDp() }

        Box(
            modifier = Modifier
                .size(viewWDp, viewHDp)
                .clipToBounds(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .requiredSize(drawWDp, drawHDp)
                    .graphicsLayer {
                        scaleX = scaleXSign
                        scaleY = scaleYSign
                        rotationZ = totalRotationDegrees
                        translationX = translateX
                        translationY = translateY
                    },
            ) {
                content(Modifier.fillMaxSize())
            }
            viewportOverlay?.invoke()
        }
    }
}
