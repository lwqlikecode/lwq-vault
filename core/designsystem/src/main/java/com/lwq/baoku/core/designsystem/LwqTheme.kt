package com.lwq.baoku.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.lwq.baoku.core.designsystem.theme.BaTheme
import com.lwq.baoku.core.designsystem.theme.LwqColors
import com.lwq.baoku.core.designsystem.theme.LwqTokens
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/** Which design language the screens are rendered in. Order is part of persisted names. */
enum class LwqSkin { Material3, Miuix, BlueArchive }

/** Display name of a skin in the theme picker. */
val LwqSkin.label: String
    get() = when (this) {
        LwqSkin.Material3 -> "Google Material 3"
        LwqSkin.Miuix -> "MiuiX"
        LwqSkin.BlueArchive -> "Blue Archive"
    }

/** One-line description shown under [label] in the theme picker. */
val LwqSkin.hint: String
    get() = when (this) {
        LwqSkin.Material3 -> "标准 Material Design 界面"
        LwqSkin.Miuix -> "类 HyperOS 风格界面"
        LwqSkin.BlueArchive -> "蔚蓝档案风格界面"
    }

/** Light/dark preference, independent of the skin. */
enum class LwqThemeMode { System, Light, Dark }

fun LwqThemeMode.resolveDark(systemDark: Boolean): Boolean = when (this) {
    LwqThemeMode.System -> systemDark
    LwqThemeMode.Light -> false
    LwqThemeMode.Dark -> true
}

/**
 * Single theme entry point for every screen.
 *
 * Screens never call Material3 or Miuix theming directly - they call this and then read
 * [LocalLwqTokens], so the skin can be switched at runtime without touching feature
 * modules. Each branch installs its own upstream theme (Miuix widgets need MiuixTheme
 * above them, Material3 widgets need MaterialTheme) and then publishes the same
 * semantic tokens on top.
 *
 * [themeMode] is shared by every skin on purpose: Miuix's default controller does not
 * follow the system, so without this the skins would disagree on light/dark.
 */
@Composable
fun LwqTheme(
    skin: LwqSkin = LwqSkin.Miuix,
    themeMode: LwqThemeMode = LwqThemeMode.System,
    content: @Composable () -> Unit,
) {
    val darkTheme = themeMode.resolveDark(isSystemInDarkTheme())

    CompositionLocalProvider(LocalLwqSkin provides skin) {
        when (skin) {
            LwqSkin.Miuix -> {
                val controller = remember(darkTheme) {
                    ThemeController(
                        colorSchemeMode = if (darkTheme) ColorSchemeMode.Dark else ColorSchemeMode.Light,
                    )
                }
                MiuixTheme(controller) {
                    val colors = MiuixTheme.colorScheme
                    // Miuix's own light palette uses #FFFFFF for both background and
                    // surface, so cards vanish. These two values are ours on purpose:
                    // page grey, cards white (inverted for dark).
                    val page = if (darkTheme) Color(0xFF000000) else Color(0xFFF7F7F7)
                    val card = if (darkTheme) Color(0xFF1C1C1C) else Color(0xFFFFFFFF)
                    val block = if (darkTheme) Color(0xFF2A2A2A) else Color(0xFFF2F2F2)
                    // Popups must read as lifted in BOTH modes: brighter than the card they
                    // cover. In light mode that means pure white, not the grey block colour.
                    val elevated = if (darkTheme) Color(0xFF2E2E2E) else Color(0xFFFFFFFF)
                    // Miuix's own primaryContainer is a saturated blue; the muted indigo
                    // keeps selected rows readable instead of shouting.
                    val container = if (darkTheme) Color(0xFF2E3550) else Color(0xFFDCE3FF)
                    val tokens = LwqTokens(
                        colors = LwqColors(
                            background = page,
                            surface = card,
                            surfaceVariant = block,
                            elevated = elevated,
                            primary = colors.primary,
                            onPrimary = colors.onPrimary,
                            primaryContainer = container,
                            // Miuix's palette has no "error" semantic token we can read
                            // here, so these two are ours: warm enough to flag an overdue
                            // task in dark mode without glowing.
                            danger = if (darkTheme) Color(0xFFFF8A80) else Color(0xFFD93025),
                            textPrimary = if (darkTheme) Color(0xFFF2F2F2) else Color(0xFF111111),
                            textSecondary = if (darkTheme) Color(0xFF9A9A9A) else Color(0xFF6B6B6B),
                            divider = colors.dividerLine,
                            hairline = if (darkTheme) Color(0x1FFFFFFF) else Color(0x14000000),
                            isLight = !darkTheme,
                        ),
                    )
                    CompositionLocalProvider(LocalLwqTokens provides tokens, content = content)
                }
            }

            LwqSkin.Material3 -> {
                val scheme = if (darkTheme) {
                    darkColorScheme(
                        primary = MaterialIndigo,
                        // M3's default dark primaryContainer is violet; the reference UI
                        // (and our accent) is a muted indigo.
                        primaryContainer = Color(0xFF3C4A6B),
                        onPrimaryContainer = Color(0xFFDDE3FF),
                    )
                } else {
                    lightColorScheme(
                        primary = MaterialIndigo,
                        primaryContainer = Color(0xFFDCE3FF),
                        onPrimaryContainer = Color(0xFF10193A),
                    )
                }
                MaterialTheme(colorScheme = scheme) {
                    val tokens = LwqTokens(
                        colors = LwqColors(
                            background = scheme.background,
                            // surfaceContainer* reads as a card against the background;
                            // plain `surface` is nearly identical to it in M3.
                            surface = scheme.surfaceContainerHigh,
                            surfaceVariant = scheme.surfaceContainerHighest,
                            elevated = scheme.surfaceContainerHighest,
                            primary = scheme.primary,
                            onPrimary = scheme.onPrimary,
                            primaryContainer = scheme.primaryContainer,
                            danger = scheme.error,
                            textPrimary = scheme.onSurface,
                            textSecondary = scheme.onSurfaceVariant,
                            divider = scheme.outlineVariant,
                            hairline = if (darkTheme) Color(0x1FFFFFFF) else Color(0x14000000),
                            isLight = !darkTheme,
                        ),
                    )
                    CompositionLocalProvider(LocalLwqTokens provides tokens, content = content)
                }
            }

            LwqSkin.BlueArchive -> {
                // Stock MaterialTheme host (never MiuixTheme above it), with every scheme
                // role replaced by the Blue Archive palette so no baseline purple leaks in.
                // Glass is disabled there too: LwqGlass only runs under LwqSkin.Miuix.
                MaterialTheme(colorScheme = BaTheme.materialColors(darkTheme)) {
                    val tokens = LwqTokens(colors = BaTheme.colors(darkTheme))
                    CompositionLocalProvider(LocalLwqTokens provides tokens, content = content)
                }
            }
        }
    }
}

/** Material 3 branch's seed colour, so the two skins are visibly different. */
private val MaterialIndigo = Color(0xFF3A6DF0)
