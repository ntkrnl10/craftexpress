package com.craftexpress.app.editing.face

import androidx.compose.runtime.Immutable

/**
 * Non-destructive parametric portrait reshape configuration operating strictly via local
 * C1-continuous geometric displacement warps inside detected face bounds.
 *
 * All adjustment values use percentages in `-100f..100f` with `0f` as exact identity.
 */
@Immutable
data class FaceReshapeAdjustments(
    val eyeSize: Float = 0f,
    val noseSlim: Float = 0f,
    val jawSlim: Float = 0f,
    val lipFullness: Float = 0f,
    val faceIndex: Int = 0,
) {
    val isDefault: Boolean
        get() = eyeSize == 0f &&
            noseSlim == 0f &&
            jawSlim == 0f &&
            lipFullness == 0f &&
            faceIndex == 0

    val hasActiveWarp: Boolean
        get() = eyeSize != 0f || noseSlim != 0f || jawSlim != 0f || lipFullness != 0f

    fun validated(): FaceReshapeAdjustments = FaceReshapeAdjustments(
        eyeSize = finiteOrZero(eyeSize).coerceIn(MIN_VALUE, MAX_VALUE),
        noseSlim = finiteOrZero(noseSlim).coerceIn(MIN_VALUE, MAX_VALUE),
        jawSlim = finiteOrZero(jawSlim).coerceIn(MIN_VALUE, MAX_VALUE),
        lipFullness = finiteOrZero(lipFullness).coerceIn(MIN_VALUE, MAX_VALUE),
        faceIndex = faceIndex.coerceAtLeast(0),
    )

    private fun finiteOrZero(v: Float): Float = if (v.isFinite()) v else 0f

    companion object {
        const val MIN_VALUE: Float = -100f
        const val MAX_VALUE: Float = 100f
        val Default: FaceReshapeAdjustments = FaceReshapeAdjustments()
    }
}
