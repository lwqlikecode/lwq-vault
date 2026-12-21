package com.lwq.baoku.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.lwq.baoku.core.designsystem.components.BaPalette

/**
 * Blue Archive skin palette and its Material 3 bridge.
 *
 * The skin keeps stock Material primitives underneath (MaterialTheme above the screens),
 * so every role is filled with a blue-family colour: cyan-blue primary, white cards,
 * navy text, pale-blue secondary surfaces and a small yellow accent. Plain Material's
 * baseline palette is purple, so nothing falls through to the default scheme.
 */
object BaTheme {
    /** Cyan-blue primary operation fill; the value lives in [BaPalette] only. */
    val Primary = BaPalette.Cyan

    /** Yellow accent; used sparingly (selection marks, key highlights). */
    val Accent = BaPalette.Yellow

    private val LightBackground = Color(0xFFE7F3FF)
    private val LightSurface = Color(0xFFFFFFFF)
    private val LightSurfaceVariant = BaPalette.LightBlue
    private val LightOnPrimary = Color(0xFF0B2338)
    private val LightPrimaryContainer = Color(0xFFD6EEFF)
    private val LightTextPrimary = Color(0xFF0F2A44)
    private val LightTextSecondary = Color(0xFF4F6E8C)
    private val LightDivider = Color(0xFFBCD7EC)
    private val LightDanger = Color(0xFFC0392B)
    private val LightHairline = Color(0x1F0F2A44)

    private val DarkBackground = Color(0xFF0B1B2B)
    private val DarkSurface = Color(0xFF12283C)
    private val DarkSurfaceVariant = Color(0xFF1A3550)
    private val DarkElevated = Color(0xFF1E3B58)
    private val DarkOnPrimary = Color(0xFF062333)
    private val DarkPrimaryContainer = Color(0xFF1B4C66)
    private val DarkTextPrimary = Color(0xFFEAF4FF)
    private val DarkTextSecondary = Color(0xFFA6C2DB)
    private val DarkDivider = Color(0xFF2C4C6A)
    private val DarkDanger = Color(0xFFFF8A80)
    private val DarkHairline = Color(0x33C9E6FF)

    /** Semantic tokens for the Blue Archive skin, in light or deep-blue dark mode. */
    fun colors(dark: Boolean): LwqColors = if (dark) {
        LwqColors(
            background = DarkBackground,
            surface = DarkSurface,
            surfaceVariant = DarkSurfaceVariant,
            elevated = DarkElevated,
            primary = Primary,
            onPrimary = DarkOnPrimary,
            primaryContainer = DarkPrimaryContainer,
            accent = Accent,
            danger = DarkDanger,
            textPrimary = DarkTextPrimary,
            textSecondary = DarkTextSecondary,
            divider = DarkDivider,
            hairline = DarkHairline,
            isLight = false,
        )
    } else {
        LwqColors(
            background = LightBackground,
            surface = LightSurface,
            surfaceVariant = LightSurfaceVariant,
            elevated = LightSurface,
            primary = Primary,
            onPrimary = LightOnPrimary,
            primaryContainer = LightPrimaryContainer,
            accent = Accent,
            danger = LightDanger,
            textPrimary = LightTextPrimary,
            textSecondary = LightTextSecondary,
            divider = LightDivider,
            hairline = LightHairline,
            isLight = true,
        )
    }

    /** Complete Material 3 scheme for the Blue Archive skin, free of the default purple. */
    fun materialColors(dark: Boolean): ColorScheme = if (dark) darkScheme() else lightScheme()

    private fun lightScheme(): ColorScheme = lightColorScheme(
        primary = Primary,
        onPrimary = LightOnPrimary,
        primaryContainer = LightPrimaryContainer,
        onPrimaryContainer = LightTextPrimary,
        inversePrimary = Color(0xFF1D6B8C),
        secondary = Color(0xFF2F6F91),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = LightSurfaceVariant,
        onSecondaryContainer = LightTextPrimary,
        tertiary = Accent,
        onTertiary = LightTextPrimary,
        tertiaryContainer = Color(0xFFFFF0B8),
        onTertiaryContainer = LightTextPrimary,
        background = LightBackground,
        onBackground = LightTextPrimary,
        surface = LightSurface,
        onSurface = LightTextPrimary,
        surfaceVariant = LightSurfaceVariant,
        onSurfaceVariant = LightTextSecondary,
        surfaceTint = Primary,
        inverseSurface = LightTextPrimary,
        inverseOnSurface = LightSurfaceVariant,
        error = LightDanger,
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFBE0DC),
        onErrorContainer = Color(0xFF5A1A12),
        outline = Color(0xFF8FB0C9),
        outlineVariant = LightDivider,
        scrim = Color(0xFF000000),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceDim = Color(0xFFD5E6F5),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF3F9FF),
        surfaceContainer = Color(0xFFEDF6FF),
        surfaceContainerHigh = Color(0xFFE7F3FF),
        surfaceContainerHighest = Color(0xFFE0EFFD),
    )

    private fun darkScheme(): ColorScheme = darkColorScheme(
        primary = Primary,
        onPrimary = DarkOnPrimary,
        primaryContainer = DarkPrimaryContainer,
        onPrimaryContainer = Color(0xFFE6F6FF),
        inversePrimary = Color(0xFF1D6B8C),
        secondary = Color(0xFF9CCBEA),
        onSecondary = Color(0xFF062333),
        secondaryContainer = DarkSurfaceVariant,
        onSecondaryContainer = DarkTextPrimary,
        tertiary = Accent,
        onTertiary = LightTextPrimary,
        tertiaryContainer = Color(0xFF4E4318),
        onTertiaryContainer = Color(0xFFFFF0B8),
        background = DarkBackground,
        onBackground = DarkTextPrimary,
        surface = DarkSurface,
        onSurface = DarkTextPrimary,
        surfaceVariant = DarkSurfaceVariant,
        onSurfaceVariant = DarkTextSecondary,
        surfaceTint = Primary,
        inverseSurface = Color(0xFFEAF4FF),
        inverseOnSurface = LightTextPrimary,
        error = DarkDanger,
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF6C8FAB),
        outlineVariant = DarkDivider,
        scrim = Color(0xFF000000),
        surfaceBright = Color(0xFF2A4A68),
        surfaceDim = Color(0xFF0A1826),
        surfaceContainerLowest = Color(0xFF0A1826),
        surfaceContainerLow = Color(0xFF102336),
        surfaceContainer = Color(0xFF13293E),
        surfaceContainerHigh = Color(0xFF173047),
        surfaceContainerHighest = Color(0xFF1C3A54),
    )
}
