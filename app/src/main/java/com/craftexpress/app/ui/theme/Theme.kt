package com.craftexpress.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

fun isDarkThemeFor(
    themeMode: AppThemeMode,
    systemInDarkTheme: Boolean,
): Boolean = when (themeMode) {
    AppThemeMode.DARKROOM,
    AppThemeMode.DARK,
    -> true
    AppThemeMode.LIGHT -> false
    AppThemeMode.SYSTEM -> systemInDarkTheme
}

internal fun shouldUseDynamicColor(
    useDynamicColor: Boolean,
    forceDarkroomNeutral: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean = !forceDarkroomNeutral && useDynamicColor && sdkInt >= Build.VERSION_CODES.S

/**
 * Applies the CraftExpress Material 3 / Material 3 Expressive theme.
 *
 * - Supports user-selected [AppThemeMode] (`DARKROOM`, `SYSTEM`, `DARK`, `LIGHT`).
 * - Applies Android 12+ wallpaper-derived dynamic color whenever [useDynamicColor] is enabled.
 *   In [AppThemeMode.DARKROOM], neutral `#111112` background and surface tones are preserved while
 *   interactive accents and containers adopt the system Material You palette.
 * - [forceDarkroomNeutral] keeps editing surfaces anchored to the neutral `#111112` darkroom
 *   palette so UI chrome never biases critical color grading or tonal judgment.
 */
@Composable
fun CraftExpressTheme(
    themeMode: AppThemeMode = AppThemeMode.DARKROOM,
    useDynamicColor: Boolean = false,
    forceDarkroomNeutral: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    LocalConfiguration.current
    val useDark = if (forceDarkroomNeutral) true else isDarkThemeFor(themeMode, systemDark)
    val dynamicAllowed = shouldUseDynamicColor(
        useDynamicColor = useDynamicColor,
        forceDarkroomNeutral = forceDarkroomNeutral,
    )

    val colorScheme = when {
        dynamicAllowed -> {
            val context = LocalContext.current
            val dynamicScheme = if (useDark) {
                dynamicDarkColorScheme(context)
            } else {
                dynamicLightColorScheme(context)
            }
            if (themeMode == AppThemeMode.DARKROOM) {
                dynamicScheme.copy(
                    background = DarkBackground,
                    surface = DarkSurface,
                )
            } else {
                dynamicScheme
            }
        }
        useDark -> CraftExpressDarkColorScheme
        else -> CraftExpressLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = CraftExpressTypography,
        content = content,
    )
}

@Composable
fun CraftExpressTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit,
) {
    CraftExpressTheme(
        themeMode = if (darkTheme) AppThemeMode.DARKROOM else AppThemeMode.LIGHT,
        useDynamicColor = false,
        content = content,
    )
}
