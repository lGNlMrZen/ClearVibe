package com.zeinatsu.clearvibe.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color

// Base Neutrals
val DarkSurface = Color(0xFF121316)
val DarkSurfaceContainer = Color(0xFF1B1B1F)
val DarkSurfaceContainerHigh = Color(0xFF232428)
val DarkTextPrimary = Color(0xFFE4E2E6)
val DarkTextSecondary = Color(0xFF909094)

val LightSurface = Color(0xFFF8F9FA)
val LightSurfaceContainer = Color(0xFFF0F2F5)
val LightSurfaceContainerHigh = Color(0xFFE8EAED)
val LightTextPrimary = Color(0xFF191C1E)
val LightTextSecondary = Color(0xFF74777F)

// Pastel Accent Palettes
enum class PastelPalette(
    val label: String,
    val primary: Color,
    val container: Color,
    val onContainer: Color
) {
    SkyBlue(
        label = "Biru Langit",
        primary = Color(0xFF38BDF8),
        container = Color(0xFFE0F2FE),
        onContainer = Color(0xFF0369A1)
    ),
    SoftLavender(
        label = "Lavender Lembut",
        primary = Color(0xFFBDB4FE),
        container = Color(0xFFF3E8FF),
        onContainer = Color(0xFF6B21A8)
    ),
    FreshMint(
        label = "Mint Segar",
        primary = Color(0xFF34D399),
        container = Color(0xFFD1FAE5),
        onContainer = Color(0xFF047857)
    ),
    WarmPeach(
        label = "Peach Hangat",
        primary = Color(0xFFFB923C),
        container = Color(0xFFFFEDD5),
        onContainer = Color(0xFFC2410C)
    ),
    SakuraBlossom(
        label = "Sakura Blossom",
        primary = Color(0xFFF472B6),
        container = Color(0xFFFCE7F3),
        onContainer = Color(0xFFBE185D)
    )
}

enum class ThemeMode { Light, Dark, System }

val LocalThemeController = compositionLocalOf {
    ThemeController(
        currentThemeMode = ThemeMode.Light,
        currentPalette = PastelPalette.SkyBlue,
        smoothAnimations = true,
        onThemeModeChange = {},
        onPaletteChange = {},
        onSmoothAnimationsChange = {}
    )
}

data class ThemeController(
    val currentThemeMode: ThemeMode,
    val currentPalette: PastelPalette,
    val smoothAnimations: Boolean,
    val onThemeModeChange: (ThemeMode) -> Unit,
    val onPaletteChange: (PastelPalette) -> Unit,
    val onSmoothAnimationsChange: (Boolean) -> Unit
)

@Composable
fun ClearVibeTheme(
    themeMode: ThemeMode = ThemeMode.Light,
    palette: PastelPalette = PastelPalette.SkyBlue,
    smoothAnimations: Boolean = true,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
        ThemeMode.System -> isSystemInDarkTheme()
    }

    val duration = if (smoothAnimations) 400 else 0
    val animatedPrimary by animateColorAsState(
        targetValue = palette.primary,
        animationSpec = tween(duration),
        label = "primary"
    )
    val animatedContainer by animateColorAsState(
        targetValue = palette.container,
        animationSpec = tween(duration),
        label = "container"
    )

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = animatedPrimary,
            onPrimary = Color.Black,
            primaryContainer = animatedContainer.copy(alpha = 0.22f),
            onPrimaryContainer = palette.primary,
            surface = DarkSurface,
            onSurface = DarkTextPrimary,
            surfaceVariant = DarkSurfaceContainer,
            onSurfaceVariant = DarkTextSecondary,
            background = DarkSurface,
            onBackground = DarkTextPrimary
        )
    } else {
        lightColorScheme(
            primary = animatedPrimary,
            onPrimary = Color.White,
            primaryContainer = animatedContainer,
            onPrimaryContainer = palette.onContainer,
            surface = LightSurface,
            onSurface = LightTextPrimary,
            surfaceVariant = LightSurfaceContainer,
            onSurfaceVariant = LightTextSecondary,
            background = LightSurface,
            onBackground = LightTextPrimary
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = Shapes(
            small = RoundedCornerShape(12),
            medium = RoundedCornerShape(20),
            large = RoundedCornerShape(28)
        ),
        content = content
    )
}
