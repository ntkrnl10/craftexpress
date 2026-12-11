package com.craftexpress.app.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.frame.ExifFrameCaption
import com.craftexpress.app.editing.frame.PhotoFrameAdjustments
import com.craftexpress.app.editing.frame.PhotoFrameStyle

/**
 * Darkroom EXIF Photo Frame panel supporting border presets (`None`, `Classic White`,
 * `Polaroid`, `Camera EXIF`) and cached metadata text visibility toggle.
 */
@Composable
fun PhotoFramePanel(
    frame: PhotoFrameAdjustments,
    caption: ExifFrameCaption,
    onSelectStyle: (PhotoFrameStyle) -> Unit,
    onToggleMetadata: (Boolean) -> Unit,
    onResetFrame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .testTag("editor_frame_panel"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(id = R.string.editor_frame_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(
                onClick = onResetFrame,
                enabled = !frame.isDefault,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.testTag("frame_reset_button"),
            ) {
                Text(
                    text = stringResource(id = R.string.editor_frame_reset),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(PhotoFrameStyle.entries, key = { it.key }) { style ->
                FilterChip(
                    selected = frame.style == style,
                    onClick = { onSelectStyle(style) },
                    label = {
                        Text(
                            text = stringResource(id = frameStyleLabelRes(style)),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    modifier = Modifier
                        .height(32.dp)
                        .testTag("frame_style_${style.key}"),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
            ) {
                Text(
                    text = stringResource(id = R.string.editor_frame_show_metadata),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = caption.combinedLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = frame.showMetadata,
                onCheckedChange = onToggleMetadata,
                enabled = frame.hasActiveFrame,
                modifier = Modifier.testTag("frame_metadata_toggle"),
            )
        }
    }
}

private fun frameStyleLabelRes(style: PhotoFrameStyle): Int = when (style) {
    PhotoFrameStyle.NONE -> R.string.editor_frame_style_none
    PhotoFrameStyle.CLASSIC_WHITE -> R.string.editor_frame_style_classic
    PhotoFrameStyle.POLAROID -> R.string.editor_frame_style_polaroid
    PhotoFrameStyle.FUJIFILM_EXIF -> R.string.editor_frame_style_exif
}
