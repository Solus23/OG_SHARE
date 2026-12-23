package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.example.core.edition.VisualEditionProfile

enum class ThemeMode {
    DARK_AMOLED,
    LIGHT,
    SYSTEM
}

enum class AccentPreset(
    val label: String,
    val darkPrimary: Color,
    val lightPrimary: Color,
    val secondary: Color
) {
    ELECTRIC_BLUE("Blue", OgElectricBlue, OgLightBlue, OgCyan),
    CYAN_CORE("Cyan", Color(0xFF00B8D4), Color(0xFF00839B), Color(0xFF5CE1FF)),
    EMERALD_SYNC("Emerald", Color(0xFF1BB87E), Color(0xFF0D8A5D), Color(0xFF36D99A)),
    AMBER_PULSE("Amber", Color(0xFFE69D2E), Color(0xFFB46900), Color(0xFFFFBE55))
}

@Immutable
data class OgExtraColors(
    val voidBackground: Color,
    val deepNavy: Color,
    val elevated: Color,
    val inset: Color,
    val neoShadow: Color,
    val neoHighlight: Color,
    val glassSurface: Color,
    val glassBorder: Color,
    val cyan: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val mutedText: Color,
    val isDark: Boolean,
    val highContrast: Boolean,
    val visualProfile: VisualEditionProfile,
    val effectsDowngraded: Boolean
)

val LocalOgColors = staticCompositionLocalOf {
    OgExtraColors(
        voidBackground = OgVoid,
        deepNavy = OgDeepNavy,
        elevated = OgElevated,
        inset = OgDarkInset,
        neoShadow = OgDarkShadow,
        neoHighlight = OgDarkHighlight,
        glassSurface = OgDarkGlass,
        glassBorder = OgDarkGlassBorder,
        cyan = OgCyan,
        success = OgSuccess,
        warning = OgWarning,
        error = OgError,
        mutedText = OgMuted,
        isDark = true,
        highContrast = false,
        visualProfile = VisualEditionProfile.PERFORMANCE_NEOMORPHIC,
        effectsDowngraded = false
    )
}
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun OgShareTheme(
    themeMode: ThemeMode = ThemeMode.DARK_AMOLED,
    accentPreset: AccentPreset = AccentPreset.ELECTRIC_BLUE,
    highContrast: Boolean = false,
    reducedMotion: Boolean = false,
    visualProfile: VisualEditionProfile = VisualEditionProfile.PERFORMANCE_NEOMORPHIC,
    effectsDowngraded: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK_AMOLED -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = accentPreset.darkPrimary,
            onPrimary = if (accentPreset == AccentPreset.AMBER_PULSE) OgVoid else OgIceWhite,
            primaryContainer = accentPreset.darkPrimary.copy(alpha = 0.28f),
            onPrimaryContainer = OgIceWhite,
            secondary = accentPreset.secondary,
            onSecondary = OgVoid,
            secondaryContainer = accentPreset.secondary.copy(alpha = 0.2f),
            onSecondaryContainer = OgIceWhite,
            tertiary = OgSuccess,
            onTertiary = OgVoid,
            background = OgVoid,
            onBackground = if (highContrast) Color.White else OgIceWhite,
            surface = if (highContrast) Color(0xFF121B2B) else OgSurface,
            onSurface = if (highContrast) Color.White else OgIceWhite,
            surfaceVariant = OgDeepNavy,
            onSurfaceVariant = if (highContrast) Color(0xFFC8D6EB) else OgMuted,
            surfaceContainerLowest = OgVoid,
            surfaceContainerLow = OgDeepNavy,
            surfaceContainer = OgSurface,
            surfaceContainerHigh = OgElevated,
            surfaceContainerHighest = Color(0xFF22324D),
            outline = if (highContrast) Color(0xFF6B86B0) else OgDarkOutline,
            outlineVariant = if (highContrast) Color(0xFF425A7D) else Color(0xFF1C2B42),
            error = OgError,
            onError = OgVoid,
            errorContainer = Color(0xFF421922),
            onErrorContainer = OgIceWhite
        )
    } else {
        lightColorScheme(
            primary = accentPreset.lightPrimary,
            onPrimary = Color.White,
            primaryContainer = accentPreset.lightPrimary.copy(alpha = 0.16f),
            onPrimaryContainer = OgLightText,
            secondary = accentPreset.secondary,
            onSecondary = OgLightText,
            secondaryContainer = accentPreset.secondary.copy(alpha = 0.18f),
            onSecondaryContainer = OgLightText,
            tertiary = Color(0xFF0E9F6E),
            onTertiary = Color.White,
            background = if (highContrast) Color(0xFFF6F9FE) else OgLightBg,
            onBackground = if (highContrast) Color.Black else OgLightText,
            surface = if (highContrast) Color.White else OgLightSurface,
            onSurface = if (highContrast) Color.Black else OgLightText,
            surfaceVariant = OgLightDeep,
            onSurfaceVariant = if (highContrast) Color(0xFF243347) else OgLightMuted,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = OgLightSurface,
            surfaceContainer = OgLightBg,
            surfaceContainerHigh = OgLightDeep,
            surfaceContainerHighest = Color(0xFFD3DFEE),
            outline = if (highContrast) Color(0xFF495E7A) else OgLightOutline,
            outlineVariant = if (highContrast) Color(0xFF7B90AD) else Color(0xFFD5E0EE),
            error = Color(0xFFD63047),
            onError = Color.White,
            errorContainer = Color(0xFFFFDCE0),
            onErrorContainer = Color(0xFF5D0C19)
        )
    }

    val extraColors = if (isDark) {
        OgExtraColors(
            voidBackground = OgVoid,
            deepNavy = OgDeepNavy,
            elevated = OgElevated,
            inset = OgDarkInset,
            neoShadow = OgDarkShadow,
            neoHighlight = if (highContrast) Color(0xFF4A6996) else OgDarkHighlight,
            glassSurface = if (effectsDowngraded || highContrast) Color(0xF0101827) else OgDarkGlass,
            glassBorder = accentPreset.secondary.copy(alpha = if (highContrast) 0.7f else 0.28f),
            cyan = accentPreset.secondary,
            success = OgSuccess,
            warning = OgWarning,
            error = OgError,
            mutedText = if (highContrast) Color(0xFFBFD0E8) else OgMuted,
            isDark = true,
            highContrast = highContrast,
            visualProfile = visualProfile,
            effectsDowngraded = effectsDowngraded
        )
    } else {
        OgExtraColors(
            voidBackground = if (highContrast) Color(0xFFF6F9FE) else OgLightBg,
            deepNavy = OgLightDeep,
            elevated = OgLightElevated,
            inset = OgLightInset,
            neoShadow = OgLightShadow,
            neoHighlight = OgLightHighlight,
            glassSurface = if (effectsDowngraded || highContrast) Color(0xF5FFFFFF) else OgLightGlass,
            glassBorder = accentPreset.lightPrimary.copy(alpha = if (highContrast) 0.7f else 0.3f),
            cyan = accentPreset.lightPrimary,
            success = Color(0xFF0E9F6E),
            warning = Color(0xFFB46900),
            error = Color(0xFFD63047),
            mutedText = if (highContrast) Color(0xFF2B3B52) else OgLightMuted,
            isDark = false,
            highContrast = highContrast,
            visualProfile = visualProfile,
            effectsDowngraded = effectsDowngraded
        )
    }

    CompositionLocalProvider(
        LocalOgColors provides extraColors,
        LocalReducedMotion provides (reducedMotion || effectsDowngraded)
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = OgTypography,
            shapes = OgShapes,
            content = content
        )
    }
}

object OgTheme {
    val colors: OgExtraColors
        @Composable get() = LocalOgColors.current
    val reducedMotion: Boolean
        @Composable get() = LocalReducedMotion.current
}
