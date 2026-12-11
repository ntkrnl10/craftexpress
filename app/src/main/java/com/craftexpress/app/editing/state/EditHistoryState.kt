package com.craftexpress.app.editing.state

import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.frame.PhotoFrameAdjustments
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorGradingZone
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslColorBand
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.watermark.WatermarkAdjustments

data class EditHistoryState(
    val photoId: String,
    val current: EditAdjustments = EditAdjustments.Default,
    val persistedBaseline: EditAdjustments = EditAdjustments.Default,
    val undoStack: List<EditAdjustments> = emptyList(),
    val redoStack: List<EditAdjustments> = emptyList(),
    val maxHistorySize: Int = DEFAULT_MAX_HISTORY,
) {
    init {
        require(maxHistorySize > 0) { "maxHistorySize must be positive" }
    }

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    val isDefault: Boolean
        get() = current.isDefault

    val hasAdjustments: Boolean
        get() = current.hasChanges

    val hasUnsavedChanges: Boolean
        get() = current != persistedBaseline

    fun previewAdjustment(parameter: AdjustmentParameter, value: Float): EditHistoryState {
        val updated = current.withValue(parameter, value)
        return if (updated == current) this else copy(current = updated)
    }

    fun previewAdjustments(adjustments: EditAdjustments): EditHistoryState {
        val updated = adjustments.validated()
        return if (updated == current) this else copy(current = updated)
    }

    fun applyAdjustments(adjustments: EditAdjustments): EditHistoryState {
        val updated = adjustments.validated()
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewGeometry(geometry: GeometryAdjustments): EditHistoryState {
        val updated = current.withGeometry(geometry)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyGeometry(geometry: GeometryAdjustments): EditHistoryState {
        val updated = current.withGeometry(geometry)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetGeometry(): EditHistoryState {
        if (!current.hasGeometryChanges) return this
        val updated = current.resetGeometry()
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewToneCurves(toneCurves: ToneCurveAdjustments): EditHistoryState {
        val updated = current.withToneCurves(toneCurves)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyToneCurves(toneCurves: ToneCurveAdjustments): EditHistoryState {
        val updated = current.withToneCurves(toneCurves)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetToneCurveChannel(channel: ToneCurveChannel): EditHistoryState {
        val updated = current.resetToneCurveChannel(channel)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetToneCurves(): EditHistoryState {
        if (!current.hasToneCurveChanges) return this
        return copy(
            current = current.resetToneCurves(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewHsl(hsl: HslAdjustments): EditHistoryState {
        val updated = current.withHsl(hsl)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyHsl(hsl: HslAdjustments): EditHistoryState {
        val updated = current.withHsl(hsl)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetHslBand(band: HslColorBand): EditHistoryState {
        val updated = current.resetHslBand(band)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetHsl(): EditHistoryState {
        if (!current.hasHslChanges) return this
        return copy(
            current = current.resetHsl(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewColorGrading(colorGrading: ColorGradingAdjustments): EditHistoryState {
        val updated = current.withColorGrading(colorGrading)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyColorGrading(colorGrading: ColorGradingAdjustments): EditHistoryState {
        val updated = current.withColorGrading(colorGrading)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetColorGradingZone(zone: ColorGradingZone): EditHistoryState {
        val updated = current.resetColorGradingZone(zone)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetColorGrading(): EditHistoryState {
        if (!current.hasColorGradingChanges) return this
        return copy(
            current = current.resetColorGrading(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewDetail(detail: DetailAdjustments): EditHistoryState {
        val updated = current.withDetail(detail)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyDetail(detail: DetailAdjustments): EditHistoryState {
        val updated = current.withDetail(detail)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetDetail(): EditHistoryState {
        if (!current.hasDetailChanges) return this
        return copy(
            current = current.resetDetail(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewEffects(effects: EffectsAdjustments): EditHistoryState {
        val updated = current.withEffects(effects)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyEffects(effects: EffectsAdjustments): EditHistoryState {
        val updated = current.withEffects(effects)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetPresence(): EditHistoryState {
        if (!current.effects.hasPresenceChanges) return this
        return copy(
            current = current.resetPresence(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetFilmFx(): EditHistoryState {
        if (!current.effects.hasFilmFxChanges) return this
        return copy(
            current = current.resetFilmFx(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetEffects(): EditHistoryState {
        if (!current.hasEffectsChanges) return this
        return copy(
            current = current.resetEffects(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewOptics(optics: OpticsAdjustments): EditHistoryState {
        val updated = current.withOptics(optics)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyOptics(optics: OpticsAdjustments): EditHistoryState {
        val updated = current.withOptics(optics)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetOptics(): EditHistoryState {
        if (current.optics == OpticsAdjustments.Default) return this
        return copy(
            current = current.resetOptics(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewRetouch(retouch: RetouchAdjustments): EditHistoryState {
        val updated = current.withRetouch(retouch)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyRetouch(retouch: RetouchAdjustments): EditHistoryState {
        val updated = current.withRetouch(retouch)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetRetouch(): EditHistoryState {
        if (current.retouch == RetouchAdjustments.Default) return this
        return copy(
            current = current.resetRetouch(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewFaceReshape(faceReshape: FaceReshapeAdjustments): EditHistoryState {
        val updated = current.withFaceReshape(faceReshape)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyFaceReshape(faceReshape: FaceReshapeAdjustments): EditHistoryState {
        val updated = current.withFaceReshape(faceReshape)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetFaceReshape(): EditHistoryState {
        if (current.faceReshape == FaceReshapeAdjustments.Default) return this
        return copy(
            current = current.resetFaceReshape(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewMasking(masking: MaskingAdjustments): EditHistoryState {
        val updated = current.withMasking(masking)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyMasking(masking: MaskingAdjustments): EditHistoryState {
        val updated = current.withMasking(masking)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetMasking(): EditHistoryState {
        if (current.masking == MaskingAdjustments.Default) return this
        return copy(
            current = current.resetMasking(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewVision(vision: HarmonixVisionAdjustments): EditHistoryState {
        val updated = current.withVision(vision)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyVision(vision: HarmonixVisionAdjustments): EditHistoryState {
        val updated = current.withVision(vision)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetVision(): EditHistoryState {
        if (current.vision == HarmonixVisionAdjustments.Default) return this
        return copy(
            current = current.resetVision(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewLensBlur(lensBlur: LensBlurAdjustments): EditHistoryState {
        val updated = current.withLensBlur(lensBlur)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyLensBlur(lensBlur: LensBlurAdjustments): EditHistoryState {
        val updated = current.withLensBlur(lensBlur)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetLensBlur(): EditHistoryState {
        if (current.lensBlur == LensBlurAdjustments.Default) return this
        return copy(
            current = current.resetLensBlur(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewFrame(frame: PhotoFrameAdjustments): EditHistoryState {
        val updated = current.withFrame(frame)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyFrame(frame: PhotoFrameAdjustments): EditHistoryState {
        val updated = current.withFrame(frame)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetFrame(): EditHistoryState {
        if (current.frame == PhotoFrameAdjustments.Default) return this
        return copy(
            current = current.resetFrame(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun previewWatermark(watermark: WatermarkAdjustments): EditHistoryState {
        val updated = current.withWatermark(watermark)
        return if (updated == current) this else copy(current = updated)
    }

    fun applyWatermark(watermark: WatermarkAdjustments): EditHistoryState {
        val updated = current.withWatermark(watermark)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetWatermark(): EditHistoryState {
        if (current.watermark == WatermarkAdjustments.Default) return this
        return copy(
            current = current.resetWatermark(),
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun commitPreview(snapshotBeforePreview: EditAdjustments): EditHistoryState {
        val normalizedBefore = snapshotBeforePreview.validated()
        if (current == normalizedBefore) return this
        return copy(
            undoStack = appendBounded(undoStack, normalizedBefore),
            redoStack = emptyList(),
        )
    }

    fun applyAdjustment(parameter: AdjustmentParameter, value: Float): EditHistoryState {
        val updated = current.withValue(parameter, value)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetParameter(parameter: AdjustmentParameter): EditHistoryState {
        val updated = current.resetParameter(parameter)
        if (updated == current) return this
        return copy(
            current = updated,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun resetAll(): EditHistoryState {
        if (current.isDefault) return this
        return copy(
            current = EditAdjustments.Default,
            undoStack = appendBounded(undoStack, current),
            redoStack = emptyList(),
        )
    }

    fun undo(): EditHistoryState {
        if (undoStack.isEmpty()) return this
        val previous = undoStack.last()
        return copy(
            current = previous,
            undoStack = undoStack.dropLast(1),
            redoStack = appendBounded(redoStack, current),
        )
    }

    fun redo(): EditHistoryState {
        if (redoStack.isEmpty()) return this
        val next = redoStack.last()
        return copy(
            current = next,
            undoStack = appendBounded(undoStack, current),
            redoStack = redoStack.dropLast(1),
        )
    }

    fun markSaved(): EditHistoryState = copy(persistedBaseline = current)

    private fun appendBounded(
        stack: List<EditAdjustments>,
        item: EditAdjustments,
    ): List<EditAdjustments> {
        val combined = stack + item
        return if (combined.size > maxHistorySize) {
            combined.subList(combined.size - maxHistorySize, combined.size)
        } else {
            combined
        }
    }

    companion object {
        const val DEFAULT_MAX_HISTORY = 50
    }
}
