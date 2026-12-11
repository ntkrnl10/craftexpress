package com.craftexpress.app.editing.watermark

import androidx.compose.runtime.Immutable
import kotlin.math.min

enum class WatermarkMode(val key: String) {
    NONE("none"),
    TEXT("text"),
    LOGO("logo"),
    ;

    companion object {
        fun fromKey(key: String?): WatermarkMode {
            val clean = key?.trim() ?: return NONE
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: NONE
        }
    }
}

enum class WatermarkAnchor(val key: String) {
    TOP_LEFT("top_left"),
    TOP_RIGHT("top_right"),
    CENTER("center"),
    BOTTOM_LEFT("bottom_left"),
    BOTTOM_RIGHT("bottom_right"),
    ;

    companion object {
        fun fromKey(key: String?): WatermarkAnchor {
            val clean = key?.trim() ?: return BOTTOM_RIGHT
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: BOTTOM_RIGHT
        }
    }
}

enum class WatermarkTextStyle(val key: String) {
    REGULAR("regular"),
    BOLD("bold"),
    ITALIC("italic"),
    MONOSPACE("monospace"),
    ;

    companion object {
        fun fromKey(key: String?): WatermarkTextStyle {
            val clean = key?.trim() ?: return REGULAR
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: REGULAR
        }
    }
}

enum class WatermarkColorPreset(val key: String, val argb: Int) {
    WHITE("white", 0xFFFFFFFF.toInt()),
    BLACK("black", 0xFF141416.toInt()),
    ACCENT("accent", 0xFF8AB4F8.toInt()),
    ;

    companion object {
        fun fromKey(key: String?): WatermarkColorPreset {
            val clean = key?.trim() ?: return WHITE
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: WHITE
        }
    }
}

@Immutable
data class WatermarkAdjustments(
    val mode: WatermarkMode = WatermarkMode.NONE,
    val text: String = DEFAULT_TEXT,
    val textStyle: WatermarkTextStyle = WatermarkTextStyle.BOLD,
    val colorPreset: WatermarkColorPreset = WatermarkColorPreset.WHITE,
    val logoPath: String? = null,
    val logoName: String? = null,
    val anchor: WatermarkAnchor = WatermarkAnchor.BOTTOM_RIGHT,
    val sizePercent: Float = DEFAULT_SIZE_PERCENT,
    val opacityPercent: Float = DEFAULT_OPACITY_PERCENT,
    val marginPercent: Float = DEFAULT_MARGIN_PERCENT,
) {
    val hasActiveWatermark: Boolean
        get() = when (mode) {
            WatermarkMode.NONE -> false
            WatermarkMode.TEXT -> text.isNotBlank() && opacityPercent > 0f
            WatermarkMode.LOGO -> !logoPath.isNullOrBlank() && opacityPercent > 0f
        }

    val isDefault: Boolean
        get() = mode == WatermarkMode.NONE &&
            text == DEFAULT_TEXT &&
            textStyle == WatermarkTextStyle.BOLD &&
            colorPreset == WatermarkColorPreset.WHITE &&
            logoPath == null &&
            logoName == null &&
            anchor == WatermarkAnchor.BOTTOM_RIGHT &&
            sizePercent == DEFAULT_SIZE_PERCENT &&
            opacityPercent == DEFAULT_OPACITY_PERCENT &&
            marginPercent == DEFAULT_MARGIN_PERCENT

    fun validated(): WatermarkAdjustments = WatermarkAdjustments(
        mode = mode,
        text = text.take(MAX_TEXT_LENGTH),
        textStyle = textStyle,
        colorPreset = colorPreset,
        logoPath = logoPath?.trim()?.takeIf { it.isNotEmpty() },
        logoName = logoName?.trim()?.take(MAX_NAME_LENGTH)?.takeIf { it.isNotEmpty() },
        anchor = anchor,
        sizePercent = clamp(sizePercent, MIN_SIZE_PERCENT, MAX_SIZE_PERCENT, DEFAULT_SIZE_PERCENT),
        opacityPercent = clamp(opacityPercent, 0f, 100f, DEFAULT_OPACITY_PERCENT),
        marginPercent = clamp(marginPercent, MIN_MARGIN_PERCENT, MAX_MARGIN_PERCENT, DEFAULT_MARGIN_PERCENT),
    )

    companion object {
        const val DEFAULT_TEXT = "CraftExpress"
        const val MAX_TEXT_LENGTH = 48
        const val MAX_NAME_LENGTH = 64
        const val MIN_SIZE_PERCENT = 5f
        const val MAX_SIZE_PERCENT = 50f
        const val DEFAULT_SIZE_PERCENT = 16f
        const val DEFAULT_OPACITY_PERCENT = 75f
        const val MIN_MARGIN_PERCENT = 0f
        const val MAX_MARGIN_PERCENT = 15f
        const val DEFAULT_MARGIN_PERCENT = 4f

        val Default = WatermarkAdjustments()

        private fun clamp(value: Float, min: Float, max: Float, fallback: Float): Float {
            if (!value.isFinite()) return fallback
            val c = value.coerceIn(min, max)
            return if (c == 0f) 0f else c
        }
    }
}

/**
 * Pure-Kotlin watermark layout geometry shared identically between Editor preview overlay
 * and full-resolution export baking.
 */
object WatermarkLayoutMath {

    data class WatermarkBox(
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float,
    ) {
        val right: Float get() = left + width
        val bottom: Float get() = top + height
    }

    fun computeAnchorRect(
        containerW: Float,
        containerH: Float,
        contentW: Float,
        contentH: Float,
        anchor: WatermarkAnchor,
        marginPercent: Float,
    ): WatermarkBox {
        val safeContainerW = containerW.coerceAtLeast(1f)
        val safeContainerH = containerH.coerceAtLeast(1f)
        val safeContentW = contentW.coerceIn(1f, safeContainerW)
        val safeContentH = contentH.coerceIn(1f, safeContainerH)
        val marginPx = min(safeContainerW, safeContainerH) *
            (marginPercent.coerceIn(WatermarkAdjustments.MIN_MARGIN_PERCENT, WatermarkAdjustments.MAX_MARGIN_PERCENT) / 100f)

        val maxLeft = (safeContainerW - safeContentW).coerceAtLeast(0f)
        val maxTop = (safeContainerH - safeContentH).coerceAtLeast(0f)

        val left = when (anchor) {
            WatermarkAnchor.TOP_LEFT,
            WatermarkAnchor.BOTTOM_LEFT,
            -> marginPx.coerceIn(0f, maxLeft)
            WatermarkAnchor.TOP_RIGHT,
            WatermarkAnchor.BOTTOM_RIGHT,
            -> (safeContainerW - safeContentW - marginPx).coerceIn(0f, maxLeft)
            WatermarkAnchor.CENTER -> ((safeContainerW - safeContentW) * 0.5f).coerceIn(0f, maxLeft)
        }
        val top = when (anchor) {
            WatermarkAnchor.TOP_LEFT,
            WatermarkAnchor.TOP_RIGHT,
            -> marginPx.coerceIn(0f, maxTop)
            WatermarkAnchor.BOTTOM_LEFT,
            WatermarkAnchor.BOTTOM_RIGHT,
            -> (safeContainerH - safeContentH - marginPx).coerceIn(0f, maxTop)
            WatermarkAnchor.CENTER -> ((safeContainerH - safeContentH) * 0.5f).coerceIn(0f, maxTop)
        }
        return WatermarkBox(
            left = left,
            top = top,
            width = safeContentW,
            height = safeContentH,
        )
    }
}
