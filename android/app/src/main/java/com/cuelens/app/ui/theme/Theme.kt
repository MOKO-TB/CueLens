package com.cuelens.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.cuelens.app.model.ThemeMode

@Immutable
data class CuePalette(
    val bgCanvas: Color,
    val cardSurface: Color,
    val surfaceMuted: Color,
    val surfaceSubtle: Color,
    val hudSurface: Color,
    val borderHairline: Color,
    val inkPrimary: Color,
    val onInkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val accentCoral: Color,
    val accentCoralSoft: Color,
    val accentCoralBorder: Color,
    val accentBlue: Color,
    val accentBlueSoft: Color,
    val accentEmerald: Color,
    val accentEmeraldSoft: Color,
    val accentAmber: Color,
    val accentAmberSoft: Color,
    val accentViolet: Color,
    /** 浅色模式下用于文字的同色系加深变体（保证 ≥4.5:1 对比度）；深色模式与强调色相同。 */
    val accentEmeraldInk: Color,
    val accentCoralInk: Color,
    val accentAmberInk: Color,
    val tintPeachSoft: Color,
    val tintSkySoft: Color,
    val tintLavenderSoft: Color,
    val tintMintSoft: Color,
    val isDark: Boolean
)

val LightCuePalette = CuePalette(
    bgCanvas = Color(0xFFFAFAFA),
    cardSurface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFF2F3F5),
    surfaceSubtle = Color(0xFFF8FAFC),
    hudSurface = Color(0xF2FFFFFF),
    borderHairline = Color(0xFFE6E8EC),
    inkPrimary = Color(0xFF111318),
    onInkPrimary = Color(0xFFFFFFFF),
    inkSecondary = Color(0xFF6B7280),
    inkMuted = Color(0xFF9CA3AF),
    accentCoral = Color(0xFFFF3B30),
    accentCoralSoft = Color(0xFFFEF2F2),
    accentCoralBorder = Color(0xFFFECACA),
    accentBlue = Color(0xFF2563EB),
    accentBlueSoft = Color(0xFFEFF6FF),
    accentEmerald = Color(0xFF10B981),
    accentEmeraldSoft = Color(0xFFECFDF5),
    accentAmber = Color(0xFFD97706),
    accentAmberSoft = Color(0xFFFFFBEB),
    accentViolet = Color(0xFF7C3AED),
    accentEmeraldInk = Color(0xFF047857),
    accentCoralInk = Color(0xFFB91C1C),
    accentAmberInk = Color(0xFFB45309),
    tintPeachSoft = Color(0xFFFFF1F2),
    tintSkySoft = Color(0xFFE0F2FE),
    tintLavenderSoft = Color(0xFFF3E8FF),
    tintMintSoft = Color(0xFFECFDF5),
    isDark = false
)

val DarkCuePalette = CuePalette(
    bgCanvas = Color(0xFF0D0F14),
    cardSurface = Color(0xFF161922),
    surfaceMuted = Color(0xFF202430),
    surfaceSubtle = Color(0xFF1B1F2A),
    hudSurface = Color(0xE8161922),
    borderHairline = Color(0xFF2A2F3D),
    inkPrimary = Color(0xFFF5F7FA),
    onInkPrimary = Color(0xFF111318),
    inkSecondary = Color(0xFF9CA3AF),
    inkMuted = Color(0xFF6B7280),
    accentCoral = Color(0xFFFF5A50),
    accentCoralSoft = Color(0xFF2D1618),
    accentCoralBorder = Color(0xFF5C2326),
    accentBlue = Color(0xFF60A5FA),
    accentBlueSoft = Color(0xFF17253D),
    accentEmerald = Color(0xFF34D399),
    accentEmeraldSoft = Color(0xFF122B24),
    accentAmber = Color(0xFFFBBF24),
    accentAmberSoft = Color(0xFF2C2210),
    accentViolet = Color(0xFFB69DF8),
    accentEmeraldInk = Color(0xFF34D399),
    accentCoralInk = Color(0xFFFF5A50),
    accentAmberInk = Color(0xFFFBBF24),
    tintPeachSoft = Color(0xFF2B171D),
    tintSkySoft = Color(0xFF132535),
    tintLavenderSoft = Color(0xFF241B36),
    tintMintSoft = Color(0xFF122B24),
    isDark = true
)

val LocalCuePalette = staticCompositionLocalOf { LightCuePalette }

object CueColors {
    val BgCanvas: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.bgCanvas
    val CardSurface: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.cardSurface
    val SurfaceMuted: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.surfaceMuted
    val SurfaceSubtle: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.surfaceSubtle
    val HudSurface: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.hudSurface
    val BorderHairline: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.borderHairline

    val InkPrimary: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.inkPrimary
    val OnInkPrimary: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.onInkPrimary
    val InkSecondary: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.inkSecondary
    val InkMuted: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.inkMuted

    val AccentCoral: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentCoral
    val AccentCoralSoft: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentCoralSoft
    val AccentCoralBorder: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentCoralBorder
    val AccentBlue: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentBlue
    val AccentBlueSoft: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentBlueSoft
    val AccentEmerald: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentEmerald
    val AccentEmeraldSoft: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentEmeraldSoft
    val AccentAmber: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentAmber
    val AccentAmberSoft: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentAmberSoft
    val AccentViolet: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentViolet
    val AccentEmeraldInk: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentEmeraldInk
    val AccentCoralInk: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentCoralInk
    val AccentAmberInk: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.accentAmberInk

    val TintPeachSoft: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.tintPeachSoft
    val TintSkySoft: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.tintSkySoft
    val TintLavenderSoft: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.tintLavenderSoft
    val TintMintSoft: Color @Composable @ReadOnlyComposable get() = LocalCuePalette.current.tintMintSoft
    val IsDark: Boolean @Composable @ReadOnlyComposable get() = LocalCuePalette.current.isDark
}

@Composable
fun isCueDarkTheme(themeMode: ThemeMode): Boolean {
    return when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
}

@Composable
fun CueLensTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val isDark = isCueDarkTheme(themeMode)
    val palette = if (isDark) DarkCuePalette else LightCuePalette
    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = palette.inkPrimary,
            onPrimary = palette.onInkPrimary,
            secondary = palette.accentBlue,
            onSecondary = palette.onInkPrimary,
            error = palette.accentCoral,
            onError = Color.White,
            background = palette.bgCanvas,
            onBackground = palette.inkPrimary,
            surface = palette.cardSurface,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.surfaceMuted,
            onSurfaceVariant = palette.inkSecondary,
            outline = palette.borderHairline
        )
    } else {
        lightColorScheme(
            primary = palette.inkPrimary,
            onPrimary = palette.onInkPrimary,
            secondary = palette.accentBlue,
            onSecondary = Color.White,
            error = palette.accentCoral,
            onError = Color.White,
            background = palette.bgCanvas,
            onBackground = palette.inkPrimary,
            surface = palette.cardSurface,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.surfaceMuted,
            onSurfaceVariant = palette.inkSecondary,
            outline = palette.borderHairline
        )
    }

    CompositionLocalProvider(LocalCuePalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
