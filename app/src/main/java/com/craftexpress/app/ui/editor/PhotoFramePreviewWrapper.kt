package com.craftexpress.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.craftexpress.app.editing.frame.ExifFrameCaption
import com.craftexpress.app.editing.frame.PhotoFrameAdjustments
import com.craftexpress.app.editing.frame.PhotoFrameRenderer
import com.craftexpress.app.editing.frame.PhotoFrameStyle
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryMath
import kotlin.math.min

/**
 * Zero-cost Compose preview wrapper rendering [PhotoFrameAdjustments] around the preview image
 * without triggering CPU or GPU pixel-pipeline re-renders.
 */
@Composable
fun PhotoFramePreviewWrapper(
    sourceWidth: Int,
    sourceHeight: Int,
    geometry: GeometryAdjustments,
    frame: PhotoFrameAdjustments,
    caption: ExifFrameCaption,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    val ratios = PhotoFrameRenderer.borderRatiosFor(frame)
    if (ratios == null || sourceWidth <= 0 || sourceHeight <= 0) {
        content(modifier)
        return
    }

    val validGeo = geometry.validated()
    val (baseW, baseH) = GeometryMath.baseDimensions(sourceWidth, sourceHeight, validGeo.normalizedQuarterTurns)
    val crop = if (validGeo.isIdentity) {
        CropRect.Full
    } else {
        GeometryMath.constrainCropToRotatedBounds(
            crop = validGeo.cropRect,
            baseWidth = baseW,
            baseHeight = baseH,
            straightenDegrees = validGeo.straightenDegrees,
        )
    }
    val photoAspect = ((crop.width * baseW.toFloat()) / (crop.height * baseH.toFloat())).coerceAtLeast(1e-3f)

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val availW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val availH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        // Framed aspect ratio derived from proportional border ratios so preview matches export.
        val normalizedShort = min(photoAspect, 1f)
        val totalRelW = photoAspect + 2f * ratios.sideRatio * normalizedShort
        val totalRelH = 1f + (ratios.topRatio + ratios.bottomRatio) * normalizedShort
        val fitScale = min(availW / totalRelW, availH / totalRelH)

        val frameW = (totalRelW * fitScale).coerceAtLeast(4f)
        val frameH = (totalRelH * fitScale).coerceAtLeast(4f)
        val sidePx = (ratios.sideRatio * normalizedShort * fitScale).coerceAtLeast(2f)
        val topPx = (ratios.topRatio * normalizedShort * fitScale).coerceAtLeast(2f)
        val bottomPx = (ratios.bottomRatio * normalizedShort * fitScale).coerceAtLeast(2f)
        val imgW = (frameW - sidePx * 2f).coerceAtLeast(2f)
        val imgH = (frameH - topPx - bottomPx).coerceAtLeast(2f)

        val frameWDp = with(density) { frameW.toDp() }
        val frameHDp = with(density) { frameH.toDp() }
        val sideDp = with(density) { sidePx.toDp() }
        val topDp = with(density) { topPx.toDp() }
        val bottomDp = with(density) { bottomPx.toDp() }
        val imgWDp = with(density) { imgW.toDp() }
        val imgHDp = with(density) { imgH.toDp() }

        val labelFontSizeSp = with(density) {
            (bottomPx * if (frame.style == PhotoFrameStyle.POLAROID) 0.16f else 0.24f)
                .coerceIn(7.dp.toPx(), 13.dp.toPx())
                .toSp()
        }

        Column(
            modifier = Modifier
                .size(frameWDp, frameHDp)
                .background(Color(ratios.backgroundColorArgb)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .padding(start = sideDp, end = sideDp, top = topDp)
                    .size(imgWDp, imgHDp),
                contentAlignment = Alignment.Center,
            ) {
                content(Modifier.fillMaxSize())
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(bottomDp)
                    .padding(horizontal = sideDp),
                contentAlignment = Alignment.Center,
            ) {
                if (frame.showMetadata) {
                    if (frame.style == PhotoFrameStyle.POLAROID &&
                        caption.cameraTitle != null &&
                        caption.specsLine != null
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = caption.cameraTitle,
                                color = Color(ratios.primaryTextArgb),
                                fontSize = labelFontSizeSp * 1.05f,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = caption.specsLine,
                                color = Color(ratios.secondaryTextArgb),
                                fontSize = labelFontSizeSp * 0.85f,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        Text(
                            text = caption.combinedLine,
                            color = Color(ratios.primaryTextArgb),
                            fontSize = labelFontSizeSp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = if (frame.style == PhotoFrameStyle.FUJIFILM_EXIF) {
                                FontFamily.Monospace
                            } else {
                                FontFamily.SansSerif
                            },
                            letterSpacing = 0.6.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
