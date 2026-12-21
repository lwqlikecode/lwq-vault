package com.lwq.baoku.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.LwqSkin

/**
 * Semantic colours both skins must supply. Screens read these, never a raw hex.
 */
@Immutable
data class LwqColors(
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    /** Floating layers (popups, menus): always one step brighter than [surface]. */
    val elevated: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    /** Overdue / destructive emphasis. Distinct from [primary]: a late task must not
     *  look like a highlighted one. */
    val danger: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val divider: Color,
    /** Always-visible 1dp outline for floating layers; works on white and on black. */
    val hairline: Color,
    val isLight: Boolean,
    /** Sparing secondary emphasis (Blue Archive yellow); other skins alias [primary]. */
    val accent: Color = primary,
)

@Immutable
data class LwqShapes(
    val small: Dp = 8.dp,
    val medium: Dp = 12.dp,
    val large: Dp = 20.dp,
    val pill: Dp = 28.dp,
)

@Immutable
data class LwqSpacing(
    val xs: Dp = 4.dp,
    val small: Dp = 8.dp,
    val medium: Dp = 12.dp,
    val large: Dp = 16.dp,
    val xlarge: Dp = 24.dp,
)

@Immutable
data class LwqTokens(
    val colors: LwqColors,
    val shapes: LwqShapes = LwqShapes(),
    val spacing: LwqSpacing = LwqSpacing(),
)

/** Which design language the current subtree renders in. */
val LocalLwqSkin = staticCompositionLocalOf { LwqSkin.Miuix }

/** Tokens for the current skin. Reading this outside [LwqTheme] is a bug. */
val LocalLwqTokens = staticCompositionLocalOf<LwqTokens> {
    error("LwqTheme was not applied above this composable")
}
