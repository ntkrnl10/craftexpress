package com.craftexpress.app.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import kotlin.math.roundToInt

/**
 * Darkroom Portrait Face Reshape panel (Eye Size, Nose Slim, Jaw Slim, Lip Fullness) powered by
 * offline MediaPipe 478-landmark detection with optional multi-face selector.
 */
@Composable
fun FaceReshapePanel(
    faceReshape: FaceReshapeAdjustments,
    detectedFaces: List<DetectedFace>,
    isDetectingFaces: Boolean,
    backendLabel: String?,
    onSelectFaceIndex: (Int) -> Unit,
    onPreviewFaceReshape: (FaceReshapeAdjustments) -> Unit,
    onCommitFaceReshape: () -> Unit,
    onResetFaceReshape: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = faceReshape.validated()
    val hasDetectedFace = detectedFaces.isNotEmpty()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .testTag("face_reshape_panel"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(id = R.string.editor_face_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!backendLabel.isNullOrBlank()) {
                    Text(
                        text = backendLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            TextButton(
                onClick = onResetFaceReshape,
                enabled = !valid.isDefault,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.testTag("face_reshape_reset_button"),
            ) {
                Text(
                    text = stringResource(id = R.string.editor_face_reset),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        if (isDetectingFaces) {
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainer,
            )
            Text(
                text = stringResource(id = R.string.editor_face_detecting),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        } else if (!hasDetectedFace) {
            Text(
                text = stringResource(id = R.string.editor_face_none_detected),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .testTag("face_reshape_empty_state"),
            )
        } else {
            if (detectedFaces.size > 1) {
                Spacer(modifier = Modifier.height(4.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    itemsIndexed(detectedFaces) { idx, _ ->
                        FilterChip(
                            selected = valid.faceIndex == idx,
                            onClick = { onSelectFaceIndex(idx) },
                            label = {
                                Text(
                                    text = stringResource(id = R.string.editor_face_selector_label, idx + 1),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            modifier = Modifier.height(30.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 176.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                FaceSliderRow(
                    label = stringResource(id = R.string.editor_face_eye_size),
                    value = valid.eyeSize,
                    onPreview = { v -> onPreviewFaceReshape(valid.copy(eyeSize = v.roundToInt().toFloat())) },
                    onCommit = onCommitFaceReshape,
                )
                FaceSliderRow(
                    label = stringResource(id = R.string.editor_face_nose_slim),
                    value = valid.noseSlim,
                    onPreview = { v -> onPreviewFaceReshape(valid.copy(noseSlim = v.roundToInt().toFloat())) },
                    onCommit = onCommitFaceReshape,
                )
                FaceSliderRow(
                    label = stringResource(id = R.string.editor_face_jaw_slim),
                    value = valid.jawSlim,
                    onPreview = { v -> onPreviewFaceReshape(valid.copy(jawSlim = v.roundToInt().toFloat())) },
                    onCommit = onCommitFaceReshape,
                )
                FaceSliderRow(
                    label = stringResource(id = R.string.editor_face_lip_fullness),
                    value = valid.lipFullness,
                    onPreview = { v -> onPreviewFaceReshape(valid.copy(lipFullness = v.roundToInt().toFloat())) },
                    onCommit = onCommitFaceReshape,
                )
            }
        }
    }
}

@Composable
private fun FaceSliderRow(
    label: String,
    value: Float,
    onPreview: (Float) -> Unit,
    onCommit: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var lastRounded by remember(label) { mutableFloatStateOf(value.roundToInt().toFloat()) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(86.dp),
            maxLines = 1,
        )
        Slider(
            value = value.coerceIn(FaceReshapeAdjustments.MIN_VALUE, FaceReshapeAdjustments.MAX_VALUE),
            onValueChange = { next ->
                val rounded = next.roundToInt().toFloat()
                if (lastRounded != 0f && rounded == 0f) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                lastRounded = rounded
                onPreview(rounded)
            },
            onValueChangeFinished = onCommit,
            valueRange = FaceReshapeAdjustments.MIN_VALUE..FaceReshapeAdjustments.MAX_VALUE,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier
                .weight(1f)
                .height(30.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "${value.roundToInt()}",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(42.dp),
            maxLines = 1,
        )
    }
}
