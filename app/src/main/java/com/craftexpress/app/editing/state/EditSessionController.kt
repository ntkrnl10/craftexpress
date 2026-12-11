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
import com.craftexpress.app.editing.model.EditingSession
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.persistence.EditSessionRepository
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.watermark.WatermarkAdjustments
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class EditSessionController(
    private val repository: EditSessionRepository,
    initialPhotoId: String = "",
) {
    private val _state = MutableStateFlow(EditHistoryState(photoId = initialPhotoId))
    val state: StateFlow<EditHistoryState> = _state.asStateFlow()

    private val _isGestureActive = MutableStateFlow(false)
    val isGestureActive: StateFlow<Boolean> = _isGestureActive.asStateFlow()

    private var gestureSnapshot: EditAdjustments? = null

    val activeGestureSnapshot: EditAdjustments?
        get() = gestureSnapshot

    private fun clearGestureState() {
        gestureSnapshot = null
        _isGestureActive.value = false
    }

    suspend fun loadSession(photoId: String) {
        clearGestureState()
        val saved = repository.getSession(photoId)
        val baseline = saved?.adjustments ?: EditAdjustments.Default
        _state.value = EditHistoryState(
            photoId = photoId,
            current = baseline,
            persistedBaseline = baseline,
        )
    }

    fun beginGesture() {
        if (gestureSnapshot == null) {
            gestureSnapshot = _state.value.current
        }
        _isGestureActive.value = true
    }

    fun previewAdjustment(parameter: AdjustmentParameter, value: Float) {
        _state.value = _state.value.previewAdjustment(parameter, value)
    }

    fun previewAdjustments(adjustments: EditAdjustments) {
        _state.value = _state.value.previewAdjustments(adjustments)
    }

    fun applyAdjustments(adjustments: EditAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyAdjustments(adjustments)
    }

    fun previewGeometry(geometry: GeometryAdjustments) {
        _state.value = _state.value.previewGeometry(geometry)
    }

    fun commitGesture() {
        val snapshot = gestureSnapshot
        _isGestureActive.value = false
        if (snapshot == null) return
        clearGestureState()
        _state.value = _state.value.commitPreview(snapshot)
    }

    fun applyAdjustment(parameter: AdjustmentParameter, value: Float) {
        clearGestureState()
        _state.value = _state.value.applyAdjustment(parameter, value)
    }

    fun applyGeometry(geometry: GeometryAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyGeometry(geometry)
    }

    fun resetParameter(parameter: AdjustmentParameter) {
        clearGestureState()
        _state.value = _state.value.resetParameter(parameter)
    }

    fun resetGeometry() {
        clearGestureState()
        _state.value = _state.value.resetGeometry()
    }

    fun previewToneCurves(toneCurves: ToneCurveAdjustments) {
        _state.value = _state.value.previewToneCurves(toneCurves)
    }

    fun applyToneCurves(toneCurves: ToneCurveAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyToneCurves(toneCurves)
    }

    fun resetToneCurveChannel(channel: ToneCurveChannel) {
        clearGestureState()
        _state.value = _state.value.resetToneCurveChannel(channel)
    }

    fun resetToneCurves() {
        clearGestureState()
        _state.value = _state.value.resetToneCurves()
    }

    fun previewHsl(hsl: HslAdjustments) {
        _state.value = _state.value.previewHsl(hsl)
    }

    fun applyHsl(hsl: HslAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyHsl(hsl)
    }

    fun resetHslBand(band: HslColorBand) {
        clearGestureState()
        _state.value = _state.value.resetHslBand(band)
    }

    fun resetHsl() {
        clearGestureState()
        _state.value = _state.value.resetHsl()
    }

    fun previewColorGrading(colorGrading: ColorGradingAdjustments) {
        _state.value = _state.value.previewColorGrading(colorGrading)
    }

    fun applyColorGrading(colorGrading: ColorGradingAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyColorGrading(colorGrading)
    }

    fun resetColorGradingZone(zone: ColorGradingZone) {
        clearGestureState()
        _state.value = _state.value.resetColorGradingZone(zone)
    }

    fun resetColorGrading() {
        clearGestureState()
        _state.value = _state.value.resetColorGrading()
    }

    fun previewDetail(detail: DetailAdjustments) {
        _state.value = _state.value.previewDetail(detail)
    }

    fun applyDetail(detail: DetailAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyDetail(detail)
    }

    fun resetDetail() {
        clearGestureState()
        _state.value = _state.value.resetDetail()
    }

    fun previewEffects(effects: EffectsAdjustments) {
        _state.value = _state.value.previewEffects(effects)
    }

    fun applyEffects(effects: EffectsAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyEffects(effects)
    }

    fun resetPresence() {
        clearGestureState()
        _state.value = _state.value.resetPresence()
    }

    fun resetFilmFx() {
        clearGestureState()
        _state.value = _state.value.resetFilmFx()
    }

    fun resetEffects() {
        clearGestureState()
        _state.value = _state.value.resetEffects()
    }

    fun previewOptics(optics: OpticsAdjustments) {
        _state.value = _state.value.previewOptics(optics)
    }

    fun applyOptics(optics: OpticsAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyOptics(optics)
    }

    fun resetOptics() {
        clearGestureState()
        _state.value = _state.value.resetOptics()
    }

    fun previewRetouch(retouch: RetouchAdjustments) {
        _state.value = _state.value.previewRetouch(retouch)
    }

    fun applyRetouch(retouch: RetouchAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyRetouch(retouch)
    }

    fun resetRetouch() {
        clearGestureState()
        _state.value = _state.value.resetRetouch()
    }

    fun previewFaceReshape(faceReshape: FaceReshapeAdjustments) {
        _state.value = _state.value.previewFaceReshape(faceReshape)
    }

    fun applyFaceReshape(faceReshape: FaceReshapeAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyFaceReshape(faceReshape)
    }

    fun resetFaceReshape() {
        clearGestureState()
        _state.value = _state.value.resetFaceReshape()
    }

    fun previewMasking(masking: MaskingAdjustments) {
        _state.value = _state.value.previewMasking(masking)
    }

    fun applyMasking(masking: MaskingAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyMasking(masking)
    }

    fun resetMasking() {
        clearGestureState()
        _state.value = _state.value.resetMasking()
    }

    fun previewVision(vision: HarmonixVisionAdjustments) {
        _state.value = _state.value.previewVision(vision)
    }

    fun applyVision(vision: HarmonixVisionAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyVision(vision)
    }

    fun resetVision() {
        clearGestureState()
        _state.value = _state.value.resetVision()
    }

    fun previewLensBlur(lensBlur: LensBlurAdjustments) {
        _state.value = _state.value.previewLensBlur(lensBlur)
    }

    fun applyLensBlur(lensBlur: LensBlurAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyLensBlur(lensBlur)
    }

    fun resetLensBlur() {
        clearGestureState()
        _state.value = _state.value.resetLensBlur()
    }

    fun previewFrame(frame: PhotoFrameAdjustments) {
        _state.value = _state.value.previewFrame(frame)
    }

    fun applyFrame(frame: PhotoFrameAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyFrame(frame)
    }

    fun resetFrame() {
        clearGestureState()
        _state.value = _state.value.resetFrame()
    }

    fun previewWatermark(watermark: WatermarkAdjustments) {
        _state.value = _state.value.previewWatermark(watermark)
    }

    fun applyWatermark(watermark: WatermarkAdjustments) {
        clearGestureState()
        _state.value = _state.value.applyWatermark(watermark)
    }

    fun resetWatermark() {
        clearGestureState()
        _state.value = _state.value.resetWatermark()
    }

    fun resetAll() {
        clearGestureState()
        _state.value = _state.value.resetAll()
    }

    fun undo() {
        clearGestureState()
        _state.value = _state.value.undo()
    }

    fun redo() {
        clearGestureState()
        _state.value = _state.value.redo()
    }

    suspend fun saveSession(nowEpochMs: Long = System.currentTimeMillis()) {
        val currentState = _state.value
        require(currentState.photoId.isNotBlank()) { "Cannot save session without a photoId" }
        repository.saveSession(
            EditingSession(
                photoId = currentState.photoId,
                adjustments = currentState.current,
                updatedAtEpochMs = nowEpochMs,
            ),
        )
        _state.value = currentState.markSaved()
    }
}
