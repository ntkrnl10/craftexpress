package com.craftexpress.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Neutral darkroom-inspired palette to avoid chromatic bias when evaluating photographs.
val DarkBackground = Color(0xFF111112)
val DarkSurface = Color(0xFF161719)
val DarkSurfaceContainer = Color(0xFF1D1F22)
val DarkSurfaceContainerHigh = Color(0xFF25282C)
val DarkOnSurface = Color(0xFFF1F2F4)
val DarkOnSurfaceVariant = Color(0xFF9EA3AC)
val DarkOutline = Color(0xFF3A3E45)
val DarkOutlineVariant = Color(0xFF282B30)
val DarkPrimary = Color(0xFF8FB3D9)
val DarkOnPrimary = Color(0xFF0E2033)
val DarkPrimaryContainer = Color(0xFF1E3247)
val DarkOnPrimaryContainer = Color(0xFFD6E6F7)
val DarkError = Color(0xFFD98F8F)
val DarkOnError = Color(0xFF331414)
val DarkErrorContainer = Color(0xFF3B1F21)
val DarkOnErrorContainer = Color(0xFFF5D4D4)

val LightBackground = Color(0xFFF7F7F8)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceContainer = Color(0xFFEEEEF0)
val LightSurfaceContainerHigh = Color(0xFFE5E6E9)
val LightOnSurface = Color(0xFF141517)
val LightOnSurfaceVariant = Color(0xFF555961)
val LightOutline = Color(0xFFC2C5CC)
val LightOutlineVariant = Color(0xFFDCDEE3)
val LightPrimary = Color(0xFF2E5A88)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightPrimaryContainer = Color(0xFFD7E6F7)
val LightOnPrimaryContainer = Color(0xFF102A43)
val LightError = Color(0xFFB33A3A)
val LightOnError = Color(0xFFFFFFFF)
val LightErrorContainer = Color(0xFFF9DADA)
val LightOnErrorContainer = Color(0xFF410E0B)

val CraftExpressDarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceContainer,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
)

val CraftExpressLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceContainer,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
)
