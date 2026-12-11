package com.craftexpress.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class CraftExpressThemeTokensTest {

    @Test
    fun darkSurfacesAreChromaticallyNeutral() {
        val neutralSurfaces = listOf(
            CraftExpressDarkColorScheme.background,
            CraftExpressDarkColorScheme.surface,
            CraftExpressDarkColorScheme.surfaceContainer,
            CraftExpressDarkColorScheme.surfaceContainerHigh,
        )

        neutralSurfaces.forEach { color ->
            val maxChannel = max(color.red, max(color.green, color.blue))
            val minChannel = min(color.red, min(color.green, color.blue))
            val spread255 = (maxChannel - minChannel) * 255f
            assertTrue(
                "Expected neutral dark surface, but RGB spread was $spread255 for $color",
                spread255 <= 8f,
            )
        }
    }

    @Test
    fun darkTypographyMeetsContrastTargets() {
        val primaryContrast = contrastRatio(
            CraftExpressDarkColorScheme.onBackground,
            CraftExpressDarkColorScheme.background,
        )
        val secondaryContrast = contrastRatio(
            CraftExpressDarkColorScheme.onSurfaceVariant,
            CraftExpressDarkColorScheme.background,
        )

        assertTrue("Expected primary text contrast >= 10.0, got $primaryContrast", primaryContrast >= 10.0f)
        assertTrue("Expected secondary text contrast >= 4.5, got $secondaryContrast", secondaryContrast >= 4.5f)
    }

    private fun contrastRatio(foreground: Color, background: Color): Float {
        val l1 = foreground.luminance()
        val l2 = background.luminance()
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
