package com.craftexpress.app

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.optics.LensProfileCategory
import com.craftexpress.app.editing.optics.OpticsLensProfile
import com.craftexpress.app.editing.pipeline.RenderBackend
import com.craftexpress.app.editing.presets.BuiltInPresets
import com.craftexpress.app.editing.retouch.RetouchTool
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.ui.editor.AdjustmentCategory
import com.craftexpress.app.ui.editor.PhotoEditorContent
import com.craftexpress.app.ui.editor.PhotoEditorUiState
import com.craftexpress.app.ui.theme.CraftExpressTheme
import org.junit.Rule
import org.junit.Test

class PhotoEditorScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun editorDisplaysCategoriesAdjustmentReadoutAndCompareBadge() {
        var state by mutableStateOf(
            PhotoEditorUiState.Ready(
                photoName = "DSC_1042.JPG",
                sourceBitmap = null,
                cpuPreviewFrame = null,
                activeBackend = RenderBackend.CPU_FLOAT,
                adjustments = EditAdjustments(exposure = 1.5f),
                selectedCategory = AdjustmentCategory.LIGHT,
                selectedParameter = AdjustmentParameter.EXPOSURE,
                canUndo = true,
                canRedo = false,
                hasAdjustments = true,
                isComparingOriginal = true,
                isRenderingCpu = false,
                detectedFaces = listOf(DetectedFace.syntheticTestFace()),
                detectedLensProfile = OpticsLensProfile(
                    category = LensProfileCategory.WIDE,
                    suggestedDistortion = 12f,
                    suggestedLensVignette = 16f,
                    focalLength35mm = 24,
                    isFromExif = true,
                ),
                presets = BuiltInPresets.all,
            ),
        )

        composeTestRule.setContent {
            CraftExpressTheme {
                PhotoEditorContent(
                    uiState = state,
                    snackbarHostState = SnackbarHostState(),
                    createGpuEffect = { null },
                    onNavigateBack = {},
                    onRetry = {},
                    onSelectCategory = { category ->
                        state = state.copy(
                            selectedCategory = category,
                            selectedParameter = category.parameters.firstOrNull() ?: state.selectedParameter,
                        )
                    },
                    onSelectParameter = { parameter ->
                        state = state.copy(selectedParameter = parameter)
                    },
                    onSliderPreview = { _, _ -> },
                    onSliderCommit = {},
                    onResetParameter = {},
                    onResetAll = {},
                    onUndo = {},
                    onRedo = {},
                    onToggleCompare = {},
                    onHoldCompareChanged = {},
                    onToggleChromaticAberration = { enabled ->
                        state = state.copy(
                            adjustments = state.adjustments.withOptics(
                                state.adjustments.optics.copy(removeChromaticAberration = enabled),
                            ),
                        )
                    },
                    onToggleLensCorrection = { enabled ->
                        val profile = state.detectedLensProfile
                        val nextOptics = if (enabled && profile != null &&
                            state.adjustments.optics.distortion == 0f &&
                            state.adjustments.optics.lensVignette == 0f
                        ) {
                            state.adjustments.optics.copy(
                                enableLensCorrection = true,
                                distortion = profile.suggestedDistortion,
                                lensVignette = profile.suggestedLensVignette,
                            )
                        } else {
                            state.adjustments.optics.copy(enableLensCorrection = enabled)
                        }
                        state = state.copy(
                            adjustments = state.adjustments.withOptics(nextOptics),
                        )
                    },
                    onSelectPreset = { preset ->
                        state = state.copy(
                            activePresetId = preset.id,
                            activePresetAmount = 100f,
                        )
                    },
                    onSelectRetouchTool = { tool ->
                        state = state.copy(selectedRetouchTool = tool)
                    },
                    onSelectMaskTarget = { target ->
                        state = state.copy(
                            adjustments = state.adjustments.withMasking(
                                state.adjustments.masking.copy(enabled = true, target = target),
                            ),
                        )
                    },
                    onSelectMaskSourceMode = { mode ->
                        state = state.copy(
                            adjustments = state.adjustments.withMasking(
                                state.adjustments.masking.copy(enabled = true, sourceMode = mode),
                            ),
                        )
                    },
                    onSelectMaskBrushMode = { mode ->
                        state = state.copy(maskBrushMode = mode)
                    },
                    onPreviewMasking = { masking ->
                        state = state.copy(adjustments = state.adjustments.withMasking(masking))
                    },
                    onPreviewFaceReshape = { faceReshape ->
                        state = state.copy(adjustments = state.adjustments.withFaceReshape(faceReshape))
                    },
                    onSelectVisionToneMapper = { mapper ->
                        state = state.copy(
                            adjustments = state.adjustments.withVision(
                                state.adjustments.vision.copy(toneMapper = mapper),
                            ),
                        )
                    },
                    onSelectVisionLookProfile = { profile ->
                        state = state.copy(
                            adjustments = state.adjustments.withVision(
                                state.adjustments.vision.copy(lookProfile = profile),
                            ),
                        )
                    },
                    onPreviewVision = { vision ->
                        state = state.copy(adjustments = state.adjustments.withVision(vision))
                    },
                    onResetVision = {
                        state = state.copy(adjustments = state.adjustments.withVision(HarmonixVisionAdjustments.Default))
                    },
                    onToggleMaskOverlay = {
                        state = state.copy(showMaskOverlay = !state.showMaskOverlay)
                    },
                )
            }
        }

        composeTestRule.onNodeWithText("DSC_1042.JPG").assertIsDisplayed()
        composeTestRule.onNodeWithText("+1.50 EV").assertIsDisplayed()
        composeTestRule.onNodeWithText("Original").assertIsDisplayed()
        composeTestRule.onNodeWithText("Light").assertIsDisplayed()
        composeTestRule.onNodeWithTag("editor_auto_enhance_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("Auto").assertIsDisplayed()
        composeTestRule.onNodeWithText("Color").performClick()

        composeTestRule.onAllNodesWithText("Temperature")[0].assertIsDisplayed()
        composeTestRule.onNodeWithText("Saturation").assertIsDisplayed()

        composeTestRule.onNodeWithText("Curve").performScrollTo().performClick()
        composeTestRule.onNodeWithText("RGB").assertIsDisplayed()
        composeTestRule.onNodeWithText("Red").assertIsDisplayed()

        composeTestRule.onNodeWithText("HSL").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Hue").assertIsDisplayed()
        composeTestRule.onNodeWithText("Saturation").assertIsDisplayed()
        composeTestRule.onNodeWithText("Luminance").assertIsDisplayed()

        composeTestRule.onNodeWithText("Grading").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Shadows").assertIsDisplayed()
        composeTestRule.onNodeWithText("Midtones").assertIsDisplayed()
        composeTestRule.onNodeWithText("Blending").assertIsDisplayed()
        composeTestRule.onNodeWithText("Balance").assertIsDisplayed()

        composeTestRule.onNodeWithText("Detail").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Sharpening").assertIsDisplayed()
        composeTestRule.onNodeWithText("Amount").assertIsDisplayed()
        composeTestRule.onNodeWithText("Radius").assertIsDisplayed()
        composeTestRule.onNodeWithText("Masking").assertIsDisplayed()
        composeTestRule.onNodeWithText("Noise Reduction").performClick()
        composeTestRule.onNodeWithText("Luminance NR").assertIsDisplayed()
        composeTestRule.onNodeWithText("Color NR").assertIsDisplayed()

        composeTestRule.onNodeWithText("Effects").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Presence").assertIsDisplayed()
        composeTestRule.onNodeWithText("Texture").assertIsDisplayed()
        composeTestRule.onNodeWithText("Clarity").assertIsDisplayed()
        composeTestRule.onNodeWithText("Dehaze").assertIsDisplayed()
        composeTestRule.onNodeWithText("Film FX").performClick()
        composeTestRule.onNodeWithText("Vignette").assertIsDisplayed()
        composeTestRule.onNodeWithText("Grain").assertIsDisplayed()
        composeTestRule.onNodeWithText("Glow").assertIsDisplayed()
        composeTestRule.onNodeWithText("Midpoint").assertIsDisplayed()
        composeTestRule.onNodeWithText("Feather").assertIsDisplayed()

        composeTestRule.onNodeWithTag("editor_category_bar").performScrollToNode(hasText("Vision"))
        composeTestRule.onNodeWithTag("editor_category_vision").performClick()
        composeTestRule.onNodeWithTag("harmonix_vision_panel").assertIsDisplayed()
        composeTestRule.onNodeWithText("Harmonix™ VISION").assertIsDisplayed()
        composeTestRule.onNodeWithTag("vision_tone_none").assertIsDisplayed()
        composeTestRule.onNodeWithTag("vision_tone_agx_neutral").assertIsDisplayed()
        composeTestRule.onNodeWithTag("vision_tone_agx_punch").performClick()
        composeTestRule.onNodeWithTag("vision_tone_filmic_soft").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cine Warm").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Silver B&W").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Intensity").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Threshold").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Radius").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("vision_pick_reference_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Match Strength").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("vision_reset_button").assertIsDisplayed()

        composeTestRule.onNodeWithTag("editor_category_bar").performScrollToNode(hasText("Lens Blur"))
        composeTestRule.onNodeWithTag("editor_category_lens_blur").performClick()
        composeTestRule.onNodeWithTag("lens_blur_panel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("lens_blur_depth_map_toggle").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Blur Amount").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Focal Plane").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Focus Range").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Bokeh Boost").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("lens_blur_aperture_circular").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("lens_blur_aperture_hexagonal").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("lens_blur_aperture_octagonal").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("lens_blur_reset_button").assertIsDisplayed()

        composeTestRule.onNodeWithTag("editor_category_bar").performScrollToNode(hasText("Optics"))
        composeTestRule.onNodeWithText("Optics").performClick()
        composeTestRule.onNodeWithText("Remove Chromatic Aberration").assertIsDisplayed()
        composeTestRule.onNodeWithText("Enable Lens Correction").assertIsDisplayed()
        composeTestRule.onNodeWithTag("optics_ca_switch").performClick()
        composeTestRule.onNodeWithText("Defringe").assertIsDisplayed()
        composeTestRule.onNodeWithTag("optics_lens_switch").performClick()
        composeTestRule.onNodeWithText("Distortion").assertIsDisplayed()
        composeTestRule.onNodeWithText("Lens Vignette").assertIsDisplayed()

        composeTestRule.onNodeWithTag("editor_category_bar").performScrollToNode(hasText("Presets"))
        composeTestRule.onNodeWithText("Presets").performClick()
        composeTestRule.onNodeWithText("Clean Vivid").assertIsDisplayed()
        composeTestRule.onNodeWithText("Warm Film").performClick()
        composeTestRule.onNodeWithText("Amount").assertIsDisplayed()
        composeTestRule.onNodeWithTag("presets_save_button").performClick()
        composeTestRule.onNodeWithText("Save Preset").assertIsDisplayed()
        composeTestRule.onNodeWithText("Included adjustments").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").performClick()

        composeTestRule.onNodeWithTag("editor_category_bar").performScrollToNode(hasText("Mask"))
        composeTestRule.onNodeWithText("Mask").performClick()
        composeTestRule.onNodeWithTag("mask_mode_auto_subject").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mask_mode_object_tap").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mask_mode_manual_brush").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mask_mode_face_skin").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mask_mode_object_tap").performClick()
        composeTestRule.onNodeWithText("+ Include").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mask_mode_manual_brush").performClick()
        composeTestRule.onNodeWithText("Subject").assertIsDisplayed()
        composeTestRule.onNodeWithText("Background").assertIsDisplayed()
        composeTestRule.onNodeWithText("Overlay").assertIsDisplayed()
        composeTestRule.onNodeWithTag("masking_overlay_toggle").performClick()
        composeTestRule.onNodeWithText("Background").performClick()
        composeTestRule.onNodeWithTag("mask_brush_add_chip").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("mask_brush_erase_chip").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Exposure").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Blur").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("editor_category_bar").performScrollToNode(hasText("Face"))
        composeTestRule.onNodeWithTag("editor_category_face").performClick()
        composeTestRule.onNodeWithTag("face_reshape_panel").assertIsDisplayed()
        composeTestRule.onNodeWithText("Eye Size").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Nose Slim").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Jaw Slim").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Lip Fullness").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("editor_category_bar").performScrollToNode(hasText("Retouch"))
        composeTestRule.onNodeWithText("Retouch").performClick()
        composeTestRule.onNodeWithText("Heal").assertIsDisplayed()
        composeTestRule.onNodeWithText("Red-Eye").assertIsDisplayed()
        composeTestRule.onNodeWithText("Smooth").assertIsDisplayed()
        composeTestRule.onNodeWithText("Size").assertIsDisplayed()
        composeTestRule.onNodeWithText("Red-Eye").performClick()
        composeTestRule.onNodeWithText("Darken").assertIsDisplayed()
        composeTestRule.onNodeWithText("Smooth").performClick()
        composeTestRule.onNodeWithText("Amount").assertIsDisplayed()

        composeTestRule.onNodeWithTag("editor_category_bar").performScrollToNode(hasText("Crop"))
        composeTestRule.onNodeWithText("Crop").performClick()
        composeTestRule.onNodeWithText("Straighten").assertIsDisplayed()
        composeTestRule.onAllNodesWithText("0.0°")[0].assertIsDisplayed()
        composeTestRule.onNodeWithText("Vertical").assertIsDisplayed()
        composeTestRule.onNodeWithText("Horizontal").assertIsDisplayed()
        composeTestRule.onNodeWithText("Free").assertIsDisplayed()
        composeTestRule.onNodeWithText("1:1").assertIsDisplayed()
    }
}
